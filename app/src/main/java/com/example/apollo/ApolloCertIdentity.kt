package com.example.apollo

import android.annotation.SuppressLint
import android.content.Context
import org.bouncycastle.util.encoders.Base64 as BcBase64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.InetAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Persistent RSA-2048 client identity + self-signed X.509 v3 certificate used for
 * Apollo / Sunshine GameStream mTLS pairing & streaming (:47989 / :47984).
 */
class ApolloCertIdentity private constructor(
  val uniqueId: String,
  val privateKey: PrivateKey,
  val certificate: X509Certificate,
  val certPem: String,
) {
  val certPemBytes: ByteArray = certPem.toByteArray(Charsets.US_ASCII)
  val certSignatureBytes: ByteArray = certificate.signature
  val hasClientAuthExtensions: Boolean
    get() =
      certificate.keyUsage?.let { it.isNotEmpty() && it[0] } == true &&
        certificate.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.2") == true

  fun signSha256WithRsa(data: ByteArray): ByteArray {
    val sig = Signature.getInstance("SHA256withRSA")
    sig.initSign(privateKey)
    sig.update(data)
    return sig.sign()
  }

  /**
   * Unconditionally presents our self-signed client certificate via [X509ExtendedKeyManager]
   * so Android Conscrypt never filters it out due to mismatched server CertificateRequest
   * issuer DNs in TLS 1.2 or TLS 1.3 mTLS handshakes with Apollo/Sunshine.
   */
  @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
  fun createMutualTlsSocketFactory(forceTls12: Boolean = false): Pair<SSLSocketFactory, HostnameVerifier> {
    val keyManager =
      object : X509ExtendedKeyManager() {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> =
          arrayOf(CLIENT_ALIAS)

        override fun chooseClientAlias(
          keyType: Array<out String>?,
          issuers: Array<out Principal>?,
          socket: Socket?,
        ): String = CLIENT_ALIAS

        override fun chooseEngineClientAlias(
          keyType: Array<out String>?,
          issuers: Array<out Principal>?,
          engine: SSLEngine?,
        ): String = CLIENT_ALIAS

        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

        override fun chooseServerAlias(
          keyType: String?,
          issuers: Array<out Principal>?,
          socket: Socket?,
        ): String? = null

        override fun chooseEngineServerAlias(
          keyType: String?,
          issuers: Array<out Principal>?,
          engine: SSLEngine?,
        ): String? = null

        override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
          if (alias == CLIENT_ALIAS) arrayOf(certificate) else null

        override fun getPrivateKey(alias: String?): PrivateKey? =
          if (alias == CLIENT_ALIAS) privateKey else null
      }

    val trustAll =
      arrayOf<TrustManager>(
        object : X509TrustManager {
          override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
          override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
          override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
      )

    val ctx = SSLContext.getInstance(if (forceTls12) "TLSv1.2" else "TLS")
    ctx.init(arrayOf(keyManager), trustAll, SecureRandom())
    // Note: in Java SSLSessionContext, 0 means unlimited; 1 minimizes retention and each call uses a fresh SSLContext.
    runCatching {
      ctx.clientSessionContext.sessionCacheSize = 1
      ctx.clientSessionContext.sessionTimeout = 1
    }

    val delegate = ctx.socketFactory
    val factory: SSLSocketFactory =
      if (!forceTls12) {
        delegate
      } else {
        object : SSLSocketFactory() {
          private fun configure(s: Socket): Socket {
            if (s is SSLSocket && "TLSv1.2" in s.supportedProtocols) {
              s.enabledProtocols = arrayOf("TLSv1.2")
            }
            return s
          }

          override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
          override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
          override fun createSocket(): Socket = configure(delegate.createSocket())
          override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
            configure(delegate.createSocket(s, host, port, autoClose))
          override fun createSocket(host: String?, port: Int): Socket =
            configure(delegate.createSocket(host, port))
          override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            configure(delegate.createSocket(host, port, localHost, localPort))
          override fun createSocket(host: InetAddress?, port: Int): Socket =
            configure(delegate.createSocket(host, port))
          override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            configure(delegate.createSocket(address, port, localAddress, localPort))
        }
      }

    return factory to HostnameVerifier { _, _ -> true }
  }

  companion object {
    private const val CLIENT_ALIAS = "PrismAR-RSA"

    @Volatile
    private var cached: ApolloCertIdentity? = null

    fun getOrCreate(context: Context): ApolloCertIdentity {
      cached?.let { return it }
      return synchronized(this) {
        cached?.let { return it }
        val dir = File(context.filesDir, "apollo_identity").apply { mkdirs() }
        val idFile = File(dir, "unique_id.txt")
        val keyFile = File(dir, "client_key.pkcs8")
        val certFile = File(dir, "client_cert.der")

        val uniqueId =
          if (idFile.exists()) {
            idFile.readText().trim().takeIf { it.length == 16 }
          } else {
            null
          }
            ?: ByteArray(8)
              .also { SecureRandom().nextBytes(it) }
              .joinToString("") { "%02X".format(it) }
              .also { idFile.writeText(it) }

        if (keyFile.exists() && certFile.exists()) {
          runCatching {
            val privBytes = keyFile.readBytes()
            val certBytes = certFile.readBytes()
            val privKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privBytes))
            val cert =
              CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
            val pem = toPem(cert.encoded)
            ApolloCertIdentity(uniqueId, privKey, cert, pem).also { cached = it }
          }.getOrNull()?.let { return it }
        }

        val generated = createNew(uniqueId)
        runCatching {
          keyFile.writeBytes(generated.privateKey.encoded)
          certFile.writeBytes(generated.certificate.encoded)
        }
        generated.also { cached = it }
      }
    }

    fun resetIdentity(context: Context): ApolloCertIdentity {
      return synchronized(this) {
        val dir = File(context.filesDir, "apollo_identity").apply { mkdirs() }
        File(dir, "client_key.pkcs8").delete()
        File(dir, "client_cert.der").delete()
        File(dir, "unique_id.txt").delete()
        cached = null
        getOrCreate(context)
      }
    }

    /** Also used by JVM unit tests to verify X.509 DER & PEM encoding without Android Context. */
    fun createNew(uniqueId: String = "0123456789ABCDEF"): ApolloCertIdentity {
      val kpg = KeyPairGenerator.getInstance("RSA")
      kpg.initialize(2048, SecureRandom())
      val kp = kpg.generateKeyPair()
      val certDer = buildSelfSignedX509Der(kp, commonName = "NVIDIA GameStream Client")
      val cert =
        CertificateFactory.getInstance("X.509")
          .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
      val pem = toPem(certDer)
      return ApolloCertIdentity(uniqueId, kp.private, cert, pem)
    }

    private fun toPem(derBytes: ByteArray): String {
      val b64 = BcBase64.toBase64String(derBytes)
      val lines = b64.chunked(64).joinToString("\n")
      return "-----BEGIN CERTIFICATE-----\n$lines\n-----END CERTIFICATE-----\n"
    }

    // --- Minimal Pure-Kotlin ASN.1 DER Self-Signed X.509 v3 Certificate Generator ---

    private fun buildSelfSignedX509Der(kp: KeyPair, commonName: String): ByteArray {
      val serialBytes = ByteArray(8).also { SecureRandom().nextBytes(it) }
      serialBytes[0] = (serialBytes[0].toInt() and 0x7F).toByte() // positive ASN.1 integer
      if (serialBytes[0].toInt() == 0) serialBytes[0] = 1
      val serial = derInteger(BigInteger(1, serialBytes))

      // sha256WithRSAEncryption OID: 1.2.840.113549.1.1.11 + NULL
      val sigAlg =
        derSequence(
          derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11)),
          byteArrayOf(0x05, 0x00),
        )

      // Name: CN=<commonName>
      val name =
        derSequence(
          derSet(
            derSequence(
              derOid(intArrayOf(2, 5, 4, 3)),
              derUtf8String(commonName),
            )
          )
        )

      val now = System.currentTimeMillis() - 3_600_000L
      val expiry = now + 10L * 365L * 24L * 3_600L * 1000L // keep UTCTime < 2050 per RFC 5280
      val validity = derSequence(derUtcTime(Date(now)), derUtcTime(Date(expiry)))

      val version = derContextSpecific(0, derInteger(BigInteger.valueOf(2))) // v3
      val subjectPublicKeyInfo = kp.public.encoded // already valid X.509 SubjectPublicKeyInfo DER

      // Extensions [3]: BasicConstraints (CA:FALSE), KeyUsage (digitalSignature | keyEncipherment),
      // and ExtendedKeyUsage (id-kp-clientAuth 1.3.6.1.5.5.7.3.2)
      val basicConstraintsExt =
        derSequence(
          derOid(intArrayOf(2, 5, 29, 19)),
          derOctetString(derSequence()),
        )
      val keyUsageExt =
        derSequence(
          derOid(intArrayOf(2, 5, 29, 15)),
          byteArrayOf(0x01, 0x01, 0xFF.toByte()), // critical = TRUE
          derOctetString(derTlv(0x03, byteArrayOf(0x05, 0xA0.toByte()))), // digitalSignature(0) + keyEncipherment(2)
        )
      val ekuExt =
        derSequence(
          derOid(intArrayOf(2, 5, 29, 37)),
          derOctetString(derSequence(derOid(intArrayOf(1, 3, 6, 1, 5, 5, 7, 3, 2)))),
        )
      val extensions = derContextSpecific(3, derSequence(basicConstraintsExt, keyUsageExt, ekuExt))

      val tbsCert =
        derSequence(
          version,
          serial,
          sigAlg,
          name, // issuer
          validity,
          name, // subject
          subjectPublicKeyInfo,
          extensions,
        )

      val sig = Signature.getInstance("SHA256withRSA")
      sig.initSign(kp.private)
      sig.update(tbsCert)
      val signatureBytes = sig.sign()

      val sigBitString = derBitString(signatureBytes)
      return derSequence(tbsCert, sigAlg, sigBitString)
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
      val out = ByteArrayOutputStream()
      out.write(tag)
      val len = content.size
      when {
        len < 128 -> out.write(len)
        len <= 0xFF -> {
          out.write(0x81)
          out.write(len)
        }
        len <= 0xFFFF -> {
          out.write(0x82)
          out.write((len ushr 8) and 0xFF)
          out.write(len and 0xFF)
        }
        else -> {
          out.write(0x83)
          out.write((len ushr 16) and 0xFF)
          out.write((len ushr 8) and 0xFF)
          out.write(len and 0xFF)
        }
      }
      out.write(content)
      return out.toByteArray()
    }

    private fun derSequence(vararg items: ByteArray): ByteArray {
      val buf = ByteArrayOutputStream()
      for (item in items) buf.write(item)
      return derTlv(0x30, buf.toByteArray())
    }

    private fun derSet(vararg items: ByteArray): ByteArray {
      val buf = ByteArrayOutputStream()
      for (item in items) buf.write(item)
      return derTlv(0x31, buf.toByteArray())
    }

    private fun derContextSpecific(tagNum: Int, item: ByteArray): ByteArray =
      derTlv(0xA0 or (tagNum and 0x1F), item)

    private fun derInteger(value: BigInteger): ByteArray = derTlv(0x02, value.toByteArray())

    private fun derBitString(bytes: ByteArray): ByteArray {
      val content = ByteArray(bytes.size + 1)
      content[0] = 0 // unused bits
      System.arraycopy(bytes, 0, content, 1, bytes.size)
      return derTlv(0x03, content)
    }

    private fun derOctetString(bytes: ByteArray): ByteArray = derTlv(0x04, bytes)

    private fun derUtf8String(text: String): ByteArray =
      derTlv(0x0C, text.toByteArray(Charsets.UTF_8))

    private fun derUtcTime(date: Date): ByteArray {
      val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
      }
      return derTlv(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun derOid(arcs: IntArray): ByteArray {
      val out = ByteArrayOutputStream()
      out.write(arcs[0] * 40 + arcs[1])
      for (i in 2 until arcs.size) {
        var v = arcs[i]
        val stack = IntArray(6)
        var sp = 0
        stack[sp++] = v and 0x7F
        v = v ushr 7
        while (v > 0) {
          stack[sp++] = (v and 0x7F) or 0x80
          v = v ushr 7
        }
        for (j in sp - 1 downTo 0) out.write(stack[j])
      }
      return derTlv(0x06, out.toByteArray())
    }
  }
}
