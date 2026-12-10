package com.example.apollo

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import com.example.model.ApolloAppEntry
import com.example.model.ApolloServerStatus
import com.example.model.ArtemisClientInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import org.bouncycastle.util.encoders.Base64 as BcBase64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class ApolloLaunchResult(
  val success: Boolean,
  val rtspUrl: String = "",
  val riKey: ByteArray = ByteArray(16),
  val riKeyId: Int = 0,
  val errorMessage: String? = null,
)

/**
 * Integration & native GameStream client for Apollo (ClassicOldSong/Apollo, the Sunshine fork)
 * and Artemis (ClassicOldSong/moonlight-android).
 */
object ApolloArtemisClient {

  const val ARTEMIS_RELEASES_URL = "https://github.com/ClassicOldSong/moonlight-android/releases"
  const val APOLLO_REPO_URL = "https://github.com/ClassicOldSong/Apollo"

  private val ARTEMIS_CANDIDATES =
    listOf(
      Triple("com.limelight.noirdebug", "Artemis (Noir)", true),
      Triple("com.limelight.artemis", "Artemis", true),
      Triple("com.limelight.noir", "Artemis / Noir", true),
      Triple("com.limelight", "Moonlight Android", false),
    )

  fun detectInstalledArtemis(context: Context): ArtemisClientInfo? {
    val pm = context.packageManager
    for ((pkg, defaultLabel, isArtemis) in ARTEMIS_CANDIDATES) {
      val intent = pm.getLaunchIntentForPackage(pkg)
      if (intent != null) {
        val label =
          runCatching {
            val ai = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(ai).toString()
          }.getOrDefault(defaultLabel)
        return ArtemisClientInfo(
          packageName = pkg,
          appLabel = label,
          isArtemisFork = isArtemis,
        )
      }
    }
    return null
  }

  fun launchArtemisClient(context: Context): Boolean {
    val installed = detectInstalledArtemis(context) ?: return false
    val intent = context.packageManager.getLaunchIntentForPackage(installed.packageName) ?: return false
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
    return runCatching {
      context.startActivity(intent)
      true
    }.getOrDefault(false)
  }

  fun buildApolloWebUiUrl(host: String, webPort: Int = 47990): String {
    val cleanHost = host.trim()
    return "https://$cleanHost:$webPort"
  }

  fun isPrivateOrLanHost(host: String): Boolean {
    val h = host.trim().lowercase(Locale.US)
    if (h.isEmpty()) return false
    if (h == "localhost" || h == "127.0.0.1" || h == "::1") return true
    if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".ts.net")) {
      return true
    }
    if (!h.contains('.') && !h.contains(':')) {
      return true
    }
    val parts = h.split(".")
    if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
      val a = parts[0].toInt()
      val b = parts[1].toInt()
      if (a == 10 || a == 127) return true
      if (a == 192 && b == 168) return true
      if (a == 172 && b in 16..31) return true
      if (a == 100 && b in 64..127) return true // Tailscale / CGNAT
    }
    return false
  }

  fun probeApolloHost(
    host: String,
    httpPort: Int = 47989,
    webPort: Int = 47990,
    adminUser: String = "",
    adminPass: String = "",
    identity: ApolloCertIdentity? = null,
  ): ApolloServerStatus {
    val cleanHost = host.trim()
    if (cleanHost.isEmpty()) {
      return ApolloServerStatus(host = host, errorMessage = "Host is empty")
    }

    val allowLanTls = isPrivateOrLanHost(cleanHost)
    val httpsPortGuess = (httpPort - 5).coerceAtLeast(1)
    val uniqueId = identity?.uniqueId ?: "0123456789ABCDEF"

    // Prefer mTLS :47984/serverinfo?uniqueid=... so PairStatus reflects PrismAR's paired cert
    val mTlsXml =
      if (identity != null) {
        fetchText(
          urlStr = "https://$cleanHost:$httpsPortGuess/serverinfo?uniqueid=$uniqueId",
          useLanTls = true,
          mTlsIdentity = identity,
        )
      } else {
        null
      }

    val xmlResponse =
      mTlsXml
        ?: fetchText("http://$cleanHost:$httpPort/serverinfo?uniqueid=$uniqueId", useLanTls = false)
        ?: fetchText("https://$cleanHost:$httpsPortGuess/serverinfo?uniqueid=$uniqueId", useLanTls = true)

    if (xmlResponse == null) {
      return ApolloServerStatus(
        host = cleanHost,
        online = false,
        webPort = webPort,
        errorMessage = "Unreachable on $cleanHost:$httpPort (check Apollo & LAN/Tailscale)",
      )
    }

    var status = parseServerInfoXml(xmlResponse, cleanHost, webPort)

    // If HTTP /serverinfo returned a non-default <HttpsPort>, retry mTLS probe on that exact port
    if (mTlsXml == null && identity != null && status.httpsPort != httpsPortGuess) {
      val exactMTlsXml =
        fetchText(
          urlStr = "https://$cleanHost:${status.httpsPort}/serverinfo?uniqueid=$uniqueId",
          useLanTls = true,
          mTlsIdentity = identity,
        )
      if (exactMTlsXml != null) {
        status = parseServerInfoXml(exactMTlsXml, cleanHost, webPort)
      }
    }

    // Query mTLS GameStream /applist when paired (gives true App IDs required for /launch)
    var entries: List<ApolloAppEntry> = emptyList()
    if (identity != null) {
      val mTlsAppsXml =
        fetchText(
          urlStr = "https://$cleanHost:${status.httpsPort}/applist?uniqueid=$uniqueId",
          useLanTls = true,
          mTlsIdentity = identity,
        )
      if (mTlsAppsXml != null) {
        entries = parseAppListEntriesXml(mTlsAppsXml)
      }
    }

    // Fallback: WebUI /api/apps if admin credentials provided
    if (entries.isEmpty() && allowLanTls && adminUser.isNotBlank() && adminPass.isNotBlank()) {
      val appsJson =
        fetchText(
          urlStr = "https://$cleanHost:$webPort/api/apps",
          useLanTls = true,
          adminUser = adminUser,
          adminPass = adminPass,
        )
      if (appsJson != null) {
        val names = parseApolloAppsJson(appsJson)
        entries = names.mapIndexed { idx, title -> ApolloAppEntry(id = idx + 1, title = title) }
      }
    }

    // Fallback: HTTP /applist
    if (entries.isEmpty()) {
      val appsXml =
        fetchText("http://$cleanHost:$httpPort/applist?uniqueid=$uniqueId", useLanTls = false)
      if (appsXml != null) {
        entries = parseAppListEntriesXml(appsXml)
      }
    }

    if (entries.isNotEmpty()) {
      status =
        status.copy(
          appEntries = entries,
          appNames = entries.map { it.title },
        )
    }
    return status
  }

  /**
   * Executes full 4-step GameStream client pairing with Apollo/Sunshine so PrismAR can
   * fetch apps and stream directly in-app. If WebUI admin credentials are provided, it
   * automatically posts the generated PIN to /api/pin concurrently while /pair waits!
   */
  suspend fun pairWithApollo(
    identity: ApolloCertIdentity,
    host: String,
    httpPort: Int = 47989,
    httpsPort: Int = 47984,
    webPort: Int = 47990,
    clientName: String = "PrismAR",
    adminUser: String = "",
    adminPass: String = "",
    onPinReady: (String) -> Unit,
  ): Pair<Boolean, String> = coroutineScope {
    val cleanHost = host.trim()
    if (cleanHost.isEmpty()) return@coroutineScope false to "Host is empty"

    val rng = SecureRandom()
    val pin = "%04d".format(Locale.US, rng.nextInt(10000))
    onPinReady(pin)

    val salt = ByteArray(16).also { rng.nextBytes(it) }
    val saltHex = bytesToHex(salt)
    val aesKey = derivePairAesKey(salt, pin)
    val certHex = bytesToHex(identity.certPemBytes)
    val baseHttp = "http://$cleanHost:$httpPort/pair?uniqueid=${identity.uniqueId}&devicename=roth&updateState=1"

    // If WebUI credentials are available on a LAN host, auto-submit the PIN while getservercert parks!
    val autoPinJob =
      if (adminUser.isNotBlank() && adminPass.isNotBlank() && isPrivateOrLanHost(cleanHost)) {
        async(Dispatchers.IO) {
          delay(450L)
          submitPairingPin(cleanHost, webPort, pin, clientName, adminUser, adminPass)
        }
      } else {
        null
      }

    // Step 1: getservercert (blocks on Apollo until PIN is entered or auto-submitted)
    val step1Xml =
      fetchText(
        urlStr = "$baseHttp&phrase=getservercert&salt=$saltHex&clientcert=$certHex",
        useLanTls = false,
        readTimeoutMs = 45_000,
      )
    val autoPinRes = autoPinJob?.await()

    if (step1Xml == null) {
      val hint = autoPinRes?.second?.let { " ($it)" }.orEmpty()
      return@coroutineScope false to "Pairing timed out waiting for PIN $pin$hint"
    }
    if (extractXmlTag(step1Xml, "paired") != "1") {
      return@coroutineScope false to "Apollo rejected getservercert pairing"
    }
    val plainCertHex = extractXmlTag(step1Xml, "plaincert")
    if (plainCertHex.isBlank()) {
      return@coroutineScope false to "Missing server certificate in pairing response"
    }

    // Validate server cert PEM
    runCatching {
      val serverPem = hexToBytes(plainCertHex)
      CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(serverPem)) as X509Certificate
    }.getOrElse {
      return@coroutineScope false to "Invalid server certificate returned"
    }

    // Step 2: clientchallenge
    val clientChallenge = ByteArray(16).also { rng.nextBytes(it) }
    val encChallenge = aesEcbEncrypt(aesKey, clientChallenge)
    val step2Xml =
      fetchText(
        urlStr = "$baseHttp&phrase=clientchallenge&clientchallenge=${bytesToHex(encChallenge)}",
        useLanTls = false,
      ) ?: return@coroutineScope false to "Failed during pairing step 2 (clientchallenge)"

    if (extractXmlTag(step2Xml, "paired") != "1") {
      return@coroutineScope false to "Pairing rejected at clientchallenge (wrong PIN?)"
    }
    val challengeRespHex = extractXmlTag(step2Xml, "challengeresponse")
    if (challengeRespHex.length < 96) {
      return@coroutineScope false to "Invalid server challenge response"
    }
    val challengeRespPlain = aesEcbDecrypt(aesKey, hexToBytes(challengeRespHex))
    if (challengeRespPlain.size < 48) {
      return@coroutineScope false to "Decrypted server challenge too short"
    }
    val serverChallenge = challengeRespPlain.copyOfRange(32, 48)

    // Step 3: serverchallengeresp
    val clientSecret = ByteArray(16).also { rng.nextBytes(it) }
    val sha = MessageDigest.getInstance("SHA-256").apply {
      update(serverChallenge)
      update(identity.certSignatureBytes)
      update(clientSecret)
    }.digest()
    val encSha = aesEcbEncrypt(aesKey, sha)
    val step3Xml =
      fetchText(
        urlStr = "$baseHttp&phrase=serverchallengeresp&serverchallengeresp=${bytesToHex(encSha)}",
        useLanTls = false,
      ) ?: return@coroutineScope false to "Failed during pairing step 3 (serverchallengeresp)"

    if (extractXmlTag(step3Xml, "paired") != "1") {
      return@coroutineScope false to "Pairing rejected at serverchallengeresp"
    }

    // Step 4: clientpairingsecret
    val signedSecret = identity.signSha256WithRsa(clientSecret)
    val secretPayload = clientSecret + signedSecret
    val step4Xml =
      fetchText(
        urlStr = "$baseHttp&phrase=clientpairingsecret&clientpairingsecret=${bytesToHex(secretPayload)}",
        useLanTls = false,
      ) ?: return@coroutineScope false to "Failed during pairing step 4 (clientpairingsecret)"

    if (extractXmlTag(step4Xml, "paired") != "1") {
      return@coroutineScope false to "Apollo rejected client pairing signature"
    }

    // Step 5: Verify mTLS pairchallenge over HTTPS (with brief settle delay + fresh socket)
    delay(250L)
    val pairChallengeUrl =
      "https://$cleanHost:$httpsPort/pair?uniqueid=${identity.uniqueId}&devicename=roth&updateState=1&phrase=pairchallenge"
    var pairChallengeRes =
      fetchTextWithStatus(
        urlStr = pairChallengeUrl,
        useLanTls = true,
        mTlsIdentity = identity,
        readTimeoutMs = 6_000,
      )
    if (pairChallengeRes.body == null || extractXmlTag(pairChallengeRes.body, "paired") != "1") {
      delay(350L)
      pairChallengeRes =
        fetchTextWithStatus(
          urlStr = pairChallengeUrl,
          useLanTls = true,
          mTlsIdentity = identity,
          readTimeoutMs = 6_000,
        )
    }

    val pairBody = pairChallengeRes.body
    val mTlsOk = pairBody != null && extractXmlTag(pairBody, "paired") == "1"
    if (mTlsOk) {
      true to "Paired with Apollo ($cleanHost) — ready to stream!"
    } else {
      val detail = pairChallengeRes.errorDetail ?: "paired=${pairBody?.let { extractXmlTag(it, "paired") } ?: "0"}"
      val certHint =
        if (!identity.hasClientAuthExtensions) " — tap Reset Cert & re-pair"
        else " — unpair old PrismAR entries in Apollo WebUI if needed"
      false to "mTLS verification failed ($cleanHost:$httpsPort: $detail)$certHint"
    }
  }

  fun launchOrResumeApolloApp(
    identity: ApolloCertIdentity,
    host: String,
    httpsPort: Int = 47984,
    appId: Int,
    width: Int = 1280,
    height: Int = 720,
    fps: Int = 60,
    currentRunningAppId: Int = 0,
  ): ApolloLaunchResult {
    val cleanHost = host.trim()
    val rng = SecureRandom()
    val riKey = ByteArray(16).also { rng.nextBytes(it) }
    val riKeyId = rng.nextInt() and 0x7FFFFFFF
    val riKeyHex = bytesToHex(riKey)

    // Probe live mTLS /serverinfo using an isolated SSLContext so session state never leaks into /launch
    var activeRunningId = currentRunningAppId
    val infoRes =
      fetchTextWithStatus(
        urlStr = "https://$cleanHost:$httpsPort/serverinfo?uniqueid=${identity.uniqueId}",
        useLanTls = true,
        mTlsIdentity = identity,
        readTimeoutMs = 5_000,
      )
    if (infoRes.body != null) {
      if (extractXmlTag(infoRes.body, "PairStatus") == "0") {
        return ApolloLaunchResult(
          success = false,
          errorMessage = "PrismAR is not paired with $cleanHost yet — tap Pair Apollo first",
        )
      }
      extractXmlTag(infoRes.body, "currentgame").toIntOrNull()?.let { activeRunningId = it }
    } else if (infoRes.errorDetail != null) {
      return ApolloLaunchResult(
        success = false,
        errorMessage = "mTLS serverinfo failed ($cleanHost:$httpsPort): ${infoRes.errorDetail}",
      )
    }

    if (activeRunningId != 0 && activeRunningId != appId) {
      fetchTextWithStatus(
        urlStr = "https://$cleanHost:$httpsPort/cancel?uniqueid=${identity.uniqueId}",
        useLanTls = true,
        mTlsIdentity = identity,
      )
      activeRunningId = 0
    }

    val mode = URLEncoder.encode("${width}x${height}x$fps", "UTF-8")
    fun buildSessionUrl(action: String): String =
      "https://$cleanHost:$httpsPort/$action" +
        "?uniqueid=${identity.uniqueId}" +
        "&appid=$appId" +
        "&mode=$mode" +
        "&additionalStates=1" +
        "&sops=0" +
        "&rikey=$riKeyHex" +
        "&rikeyid=$riKeyId" +
        "&localAudioPlayMode=0" +
        "&surroundAudioInfo=196610" +
        "&remoteControllersBitmap=0" +
        "&gcmap=0" +
        "&gcpersist=0" +
        "&corever=0"

    val firstAction = if (activeRunningId == appId) "resume" else "launch"
    var res =
      fetchTextWithStatus(
        urlStr = buildSessionUrl(firstAction),
        useLanTls = true,
        mTlsIdentity = identity,
        readTimeoutMs = 30_000,
      )

    // If /resume failed cleanly on a stale game, or returned an older rtspenc:// session, cancel and relaunch once with corever=0
    val firstCode = res.body?.let { extractAttribute(it, "status_code").toIntOrNull() } ?: res.httpCode
    val firstRtsp = res.body?.let { extractXmlTag(it, "sessionUrl0") }.orEmpty()
    if (firstAction == "resume" && (firstCode != 200 || firstRtsp.isBlank() || firstRtsp.startsWith("rtspenc://", ignoreCase = true))) {
      fetchTextWithStatus(
        urlStr = "https://$cleanHost:$httpsPort/cancel?uniqueid=${identity.uniqueId}",
        useLanTls = true,
        mTlsIdentity = identity,
      )
      res =
        fetchTextWithStatus(
          urlStr = buildSessionUrl("launch"),
          useLanTls = true,
          mTlsIdentity = identity,
          readTimeoutMs = 30_000,
        )
    }

    val xml =
      res.body
        ?: return ApolloLaunchResult(
          success = false,
          errorMessage = "Apollo /$firstAction failed: ${res.errorDetail ?: "HTTP ${res.httpCode} (pair PrismAR first)"}",
        )

    val statusCode = extractAttribute(xml, "status_code").toIntOrNull() ?: 200
    val rtspUrl = extractXmlTag(xml, "sessionUrl0")
    if (statusCode != 200 || rtspUrl.isBlank()) {
      val rawMsg = extractAttribute(xml, "status_message").ifBlank { "HTTP $statusCode launching app #$appId" }
      val msg =
        if (statusCode == 403 || statusCode == 503 || rawMsg.contains("permission", ignoreCase = true)) {
          "$rawMsg (Enable Launch Apps & Input for PrismAR in Apollo WebUI -> PIN)"
        } else {
          rawMsg
        }
      return ApolloLaunchResult(success = false, errorMessage = msg)
    }

    return ApolloLaunchResult(
      success = true,
      rtspUrl = rtspUrl,
      riKey = riKey,
      riKeyId = riKeyId,
    )
  }

  fun cancelApolloSession(
    identity: ApolloCertIdentity,
    host: String,
    httpsPort: Int = 47984,
  ): Boolean {
    val xml =
      fetchText(
        urlStr = "https://$host:$httpsPort/cancel?uniqueid=${identity.uniqueId}",
        useLanTls = true,
        mTlsIdentity = identity,
      )
    return xml != null
  }

  fun submitPairingPin(
    host: String,
    webPort: Int = 47990,
    pin: String,
    clientName: String = "PrismAR",
    adminUser: String,
    adminPass: String,
  ): Pair<Boolean, String> {
    val cleanHost = host.trim()
    val cleanPin = pin.trim()
    if (cleanHost.isEmpty() || cleanPin.length < 4) {
      return false to "Enter a valid host and 4-digit PIN"
    }
    if (!isPrivateOrLanHost(cleanHost)) {
      return false to "PIN API requires a LAN or Tailscale host (or open Web UI :$webPort)"
    }
    if (adminUser.isBlank() || adminPass.isBlank()) {
      return false to "Enter Apollo Web UI username & password, or enter PIN in Web UI :$webPort"
    }

    return runCatching {
      val url = URL("https://$cleanHost:$webPort/api/pin")
      val conn = (url.openConnection() as HttpsURLConnection).apply {
        applyLanSsl()
        requestMethod = "POST"
        connectTimeout = 4500
        readTimeout = 4500
        useCaches = false
        setRequestProperty("Connection", "close")
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Authorization", basicAuthHeader(adminUser, adminPass))
      }
      val payload =
        JSONObject().apply {
          put("pin", cleanPin)
          put("name", clientName.ifBlank { "PrismAR" })
        }.toString()
      conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

      val code = conn.responseCode
      val stream = if (code in 200..299) conn.inputStream else conn.errorStream
      val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
      conn.disconnect()

      if (code in 200..299) {
        val ok =
          runCatching { JSONObject(body).optBoolean("status", true) }.getOrDefault(true)
        if (ok) true to "PIN accepted by Apollo ($cleanHost)"
        else false to "Apollo rejected PIN (${body.take(80)})"
      } else if (code == 401) {
        false to "401 Unauthorized — check Apollo Web UI login"
      } else {
        false to "Apollo HTTP $code: ${body.take(80)}"
      }
    }.getOrElse { err ->
      false to "PIN request failed: ${err.message ?: "connection error"}"
    }
  }

  fun parseServerInfoXml(xml: String, host: String, webPort: Int = 47990): ApolloServerStatus {
    val hostname = extractXmlTag(xml, "hostname").ifBlank { host }
    val pairStatusVal = extractXmlTag(xml, "PairStatus")
    val pairStatus =
      when (pairStatusVal) {
        "1", "true" -> true
        "0", "false" -> false
        else -> null
      }
    val currentGame = extractXmlTag(xml, "currentgame").toIntOrNull() ?: 0
    val stateText = extractXmlTag(xml, "state")
    val httpsPort = extractXmlTag(xml, "HttpsPort").toIntOrNull() ?: 47984
    return ApolloServerStatus(
      host = host,
      online = true,
      hostname = hostname,
      pairStatus = pairStatus,
      currentGameId = currentGame,
      stateText = stateText,
      httpsPort = httpsPort,
      webPort = webPort,
    )
  }

  fun parseApolloAppsJson(jsonText: String): List<String> {
    return runCatching {
      val root = JSONObject(jsonText)
      val arr: JSONArray = root.optJSONArray("apps") ?: return emptyList()
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val name = obj.optString("name").trim()
          if (name.isNotEmpty()) add(name)
        }
      }
    }.getOrDefault(emptyList())
  }

  fun parseAppListXml(xml: String): List<String> =
    parseAppListEntriesXml(xml).map { it.title }.distinct()

  fun parseAppListEntriesXml(xml: String): List<ApolloAppEntry> {
    val entries = mutableListOf<ApolloAppEntry>()
    val appOpen = "<App>"
    val appClose = "</App>"
    var idx = 0
    while (idx < xml.length) {
      val s = xml.indexOf(appOpen, idx)
      if (s < 0) break
      val e = xml.indexOf(appClose, s + appOpen.length)
      if (e < 0) break
      val block = xml.substring(s + appOpen.length, e)
      val id = extractXmlTag(block, "ID").toIntOrNull()
      val title = extractXmlTag(block, "AppTitle")
      val hdr = extractXmlTag(block, "IsHdrSupported") == "1"
      if (id != null && title.isNotEmpty()) {
        entries.add(ApolloAppEntry(id = id, title = title, isHdrSupported = hdr))
      }
      idx = e + appClose.length
    }
    return entries
  }

  private fun derivePairAesKey(salt16: ByteArray, pin: String): ByteArray {
    val digest =
      MessageDigest.getInstance("SHA-256").run {
        update(salt16)
        update(pin.toByteArray(Charsets.US_ASCII))
        digest()
      }
    return digest.copyOf(16)
  }

  @SuppressLint("GetInstance")
  private fun aesEcbEncrypt(key16: ByteArray, plain: ByteArray): ByteArray {
    val cipher = Cipher.getInstance("AES/ECB/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key16, "AES"))
    return cipher.doFinal(plain)
  }

  @SuppressLint("GetInstance")
  private fun aesEcbDecrypt(key16: ByteArray, encrypted: ByteArray): ByteArray {
    val cipher = Cipher.getInstance("AES/ECB/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key16, "AES"))
    return cipher.doFinal(encrypted)
  }

  fun bytesToHex(bytes: ByteArray): String =
    bytes.joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xFF) }

  fun hexToBytes(hex: String): ByteArray {
    val clean = hex.trim()
    val len = clean.length / 2
    val out = ByteArray(len)
    for (i in 0 until len) {
      val hi = clean[i * 2].digitToInt(16)
      val lo = clean[i * 2 + 1].digitToInt(16)
      out[i] = ((hi shl 4) or lo).toByte()
    }
    return out
  }

  private fun extractXmlTag(xml: String, tag: String): String {
    val startTag = "<$tag>"
    val endTag = "</$tag>"
    val startIdx = xml.indexOf(startTag)
    if (startIdx < 0) return ""
    val valueStart = startIdx + startTag.length
    val endIdx = xml.indexOf(endTag, valueStart)
    if (endIdx < 0) return ""
    return xml.substring(valueStart, endIdx).trim()
  }

  private fun extractAttribute(xml: String, attr: String): String {
    val marker = "$attr=\""
    val idx = xml.indexOf(marker)
    if (idx < 0) return ""
    val start = idx + marker.length
    val end = xml.indexOf('"', start)
    if (end < 0) return ""
    return xml.substring(start, end)
  }

  private data class HttpTextResult(
    val httpCode: Int = -1,
    val body: String? = null,
    val errorDetail: String? = null,
  )

  private fun fetchText(
    urlStr: String,
    useLanTls: Boolean,
    adminUser: String = "",
    adminPass: String = "",
    mTlsIdentity: ApolloCertIdentity? = null,
    readTimeoutMs: Int = 4500,
  ): String? =
    fetchTextWithStatus(
      urlStr = urlStr,
      useLanTls = useLanTls,
      adminUser = adminUser,
      adminPass = adminPass,
      mTlsIdentity = mTlsIdentity,
      readTimeoutMs = readTimeoutMs,
    ).body

  private fun fetchTextWithStatus(
    urlStr: String,
    useLanTls: Boolean,
    adminUser: String = "",
    adminPass: String = "",
    mTlsIdentity: ApolloCertIdentity? = null,
    readTimeoutMs: Int = 4500,
  ): HttpTextResult {
    fun executeOnce(forceTls12: Boolean): Pair<HttpTextResult, Boolean> {
      return try {
        val mTlsPair = if (useLanTls) mTlsIdentity?.createMutualTlsSocketFactory(forceTls12 = forceTls12) else null
        val url = URL(urlStr)
        val conn =
          (url.openConnection() as HttpURLConnection).apply {
            if (useLanTls && this is HttpsURLConnection) {
              if (mTlsPair != null) {
                sslSocketFactory = mTlsPair.first
                hostnameVerifier = mTlsPair.second
              } else {
                applyLanSsl()
              }
            }
            requestMethod = "GET"
            connectTimeout = 4500
            readTimeout = readTimeoutMs
            useCaches = false
            setRequestProperty("Connection", "close")
            if (adminUser.isNotBlank() || adminPass.isNotBlank()) {
              setRequestProperty("Authorization", basicAuthHeader(adminUser, adminPass))
            }
          }
        val code = conn.responseCode
        val result =
          if (code in 200..299) {
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            HttpTextResult(httpCode = code, body = text)
          } else {
            val errText = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            HttpTextResult(
              httpCode = code,
              body = null,
              errorDetail = "HTTP $code ${errText.take(100)}".trim(),
            )
          }
        conn.disconnect()
        result to false
      } catch (e: Throwable) {
        val msg = e.message.orEmpty()
        val isSslOrPrematureClose =
          e is SSLException ||
            e.cause is SSLException ||
            e is java.io.EOFException ||
            msg.contains("ssl", ignoreCase = true) ||
            msg.contains("tls", ignoreCase = true) ||
            msg.contains("unexpected end of file", ignoreCase = true)
        HttpTextResult(
          httpCode = -1,
          body = null,
          errorDetail = e.message ?: e::class.java.simpleName,
        ) to isSslOrPrematureClose
      }
    }

    val (firstResult, firstWasSslError) = executeOnce(forceTls12 = false)
    if (firstResult.body == null && firstWasSslError && mTlsIdentity != null) {
      return executeOnce(forceTls12 = true).first
    }
    return firstResult
  }

  private fun basicAuthHeader(user: String, pass: String): String {
    val creds = "$user:$pass".toByteArray(Charsets.UTF_8)
    return "Basic " + BcBase64.toBase64String(creds)
  }

  @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
  private fun HttpsURLConnection.applyLanSsl() {
    val trustAll =
      arrayOf<TrustManager>(
        object : X509TrustManager {
          override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
          override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
          override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
      )
    val ctx = SSLContext.getInstance("TLS")
    ctx.init(null, trustAll, SecureRandom())
    sslSocketFactory = ctx.socketFactory
    hostnameVerifier = HostnameVerifier { _, _ -> true }
  }
}
