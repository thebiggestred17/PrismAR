package com.example.vnc

import android.content.Context
import org.bouncycastle.tls.CertificateRequest
import org.bouncycastle.tls.CipherSuite
import org.bouncycastle.tls.DefaultTlsClient
import org.bouncycastle.tls.ProtocolVersion
import org.bouncycastle.tls.TlsAuthentication
import org.bouncycastle.tls.TlsClientProtocol
import org.bouncycastle.tls.TlsCredentials
import org.bouncycastle.tls.TlsDHGroupVerifier
import org.bouncycastle.tls.TlsServerCertificate
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import org.bouncycastle.util.encoders.Base64 as BcBase64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * Embedded HTTP + RFC 6455 WebSocket-to-TCP RFB bridge server running on 127.0.0.1.
 * Serves the HTML5 Canvas VNC client to spatial WebView browser windows and relays
 * WebSocket binary frames directly to any target TCP VNC server (host:port), including
 * BouncyCastle-backed TLS_DH_anon (TLSVnc/TLSNone/TLSPlain) & X509 VeNCrypt (Type 19)
 * negotiation required by TigerVNC servers.
 */
class LocalVncBridgeServer(private val context: Context) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var serverSocket: ServerSocket? = null
  private var acceptJob: Job? = null

  @Volatile
  var port: Int = 0
    private set

  private val vncClientHtml: ByteArray by lazy {
    context.assets.open("vnc_client.html").use { it.readBytes() }
  }

  @Synchronized
  fun start(): Int {
    if (serverSocket != null && port > 0) return port
    val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    serverSocket = ss
    port = ss.localPort
    acceptJob =
      scope.launch {
        while (isActive && !ss.isClosed) {
          val client = runCatching { ss.accept() }.getOrNull() ?: break
          launch { handleClient(client) }
        }
      }
    return port
  }

  fun buildVncBrowserUrl(
    host: String,
    targetPort: Int,
    password: String = "",
    label: String = "",
    username: String = "",
  ): String {
    val activePort = start()
    val (cleanHost, normalizedPort) = parseVncHostAndPort(host, targetPort)
    val encodedHost = URLEncoder.encode(cleanHost, "UTF-8")
    val encodedUser = URLEncoder.encode(username, "UTF-8")
    val encodedPass = URLEncoder.encode(password, "UTF-8")
    val encodedLabel = URLEncoder.encode(label.ifBlank { "$cleanHost:$normalizedPort" }, "UTF-8")
    return "http://127.0.0.1:$activePort/vnc.html?host=$encodedHost&port=$normalizedPort&user=$encodedUser&pass=$encodedPass&label=$encodedLabel"
  }

  fun stop() {
    acceptJob?.cancel()
    runCatching { serverSocket?.close() }
    serverSocket = null
    port = 0
    scope.cancel()
  }

  private fun handleClient(client: Socket) {
    try {
      client.tcpNoDelay = true
      val input = BufferedInputStream(client.getInputStream())
      val output = client.getOutputStream()

      val requestText = readHttpHeader(input) ?: run {
        client.close()
        return
      }
      val lines = requestText.split("\r\n")
      val requestLine = lines.firstOrNull().orEmpty()
      val parts = requestLine.split(" ")
      val rawPath = parts.getOrNull(1) ?: "/"

      val headers = mutableMapOf<String, String>()
      lines.drop(1).forEach { line ->
        val idx = line.indexOf(':')
        if (idx > 0) {
          headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
      }

      if (headers["upgrade"]?.equals("websocket", ignoreCase = true) == true &&
        rawPath.startsWith("/ws")
      ) {
        val wsKey = headers["sec-websocket-key"] ?: run {
          client.close()
          return
        }
        val query = rawPath.substringAfter('?', "")
        val queryMap = parseQuery(query)
        val rawHost = queryMap["host"].orEmpty().ifBlank { "127.0.0.1" }
        val rawPort = queryMap["port"]?.toIntOrNull() ?: 5900
        val (targetHost, targetPort) = parseVncHostAndPort(rawHost, rawPort)
        val targetUser = queryMap["user"].orEmpty()
        val targetPass = queryMap["pass"].orEmpty()
        handleWebSocketTunnel(
          wsSocket = client,
          wsIn = input,
          wsOut = output,
          wsKey = wsKey,
          targetHost = targetHost,
          targetPort = targetPort,
          targetUser = targetUser,
          targetPass = targetPass,
        )
      } else if (rawPath.startsWith("/vnc.html")) {
        val body = vncClientHtml
        val header =
          "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(body)
        output.flush()
        client.close()
      } else {
        val ok = "PrismAR TigerVNC/RFB Bridge Ready".toByteArray(Charsets.UTF_8)
        val header =
          "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${ok.size}\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(ok)
        output.flush()
        client.close()
      }
    } catch (_: Throwable) {
      runCatching { client.close() }
    }
  }

  private fun handleWebSocketTunnel(
    wsSocket: Socket,
    wsIn: InputStream,
    wsOut: OutputStream,
    wsKey: String,
    targetHost: String,
    targetPort: Int,
    targetUser: String,
    targetPass: String,
  ) {
    val acceptHash =
      MessageDigest.getInstance("SHA-1")
        .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.UTF_8))
    val acceptVal = BcBase64.toBase64String(acceptHash)

    val handshakeResp =
      "HTTP/1.1 101 Switching Protocols\r\n" +
        "Upgrade: websocket\r\n" +
        "Connection: Upgrade\r\n" +
        "Sec-WebSocket-Accept: $acceptVal\r\n\r\n"
    wsOut.write(handshakeResp.toByteArray(Charsets.UTF_8))
    wsOut.flush()

    val writeLock = Any()
    val tcpSocket = Socket()
    try {
      tcpSocket.tcpNoDelay = true
      tcpSocket.connect(InetSocketAddress(targetHost, targetPort), 6500)
    } catch (e: Throwable) {
      // Surface human-readable RFB error frame so browser UI never shows generic 1002
      runCatching {
        synchronized(writeLock) {
          writeWsFrame(wsOut, 0x02, "RFB 003.008\n".toByteArray(Charsets.US_ASCII))
        }
        readNextWsBinaryPayload(wsIn, wsOut, writeLock, 12)
        sendRfbErrorAndClose(
          wsSocket = wsSocket,
          wsOut = wsOut,
          writeLock = writeLock,
          message = "TCP connect failed ($targetHost:$targetPort): ${e.message ?: "unreachable"}",
        )
      }
      runCatching { tcpSocket.close() }
      return
    }

    var tcpIn: InputStream = tcpSocket.getInputStream()
    var tcpOut: OutputStream = tcpSocket.getOutputStream()
    var tlsProtocol: TlsClientProtocol? = null
    var bannerSentToBrowser = false

    // Negotiate RFB version and TigerVNC VeNCrypt TLS (Security Type 19) transparently if needed
    try {
      tcpSocket.soTimeout = 10_000
      val serverBanner =
        readExact(tcpIn, 12) ?: throw IllegalStateException("No RFB banner from $targetHost:$targetPort")
      synchronized(writeLock) { writeWsFrame(wsOut, 0x02, serverBanner) }
      bannerSentToBrowser = true

      val browserBanner = readNextWsBinaryPayload(wsIn, wsOut, writeLock, 12)
        ?: throw IllegalStateException("Client closed before RFB version")

      val isLegacy33 = isLegacyRfb33(serverBanner)
      val negotiatedBanner =
        if (isLegacy33) {
          // Respect legacy RFB 3.3 servers without forcing 3.8 security negotiation
          serverBanner
        } else {
          browserBanner
        }
      tcpOut.write(negotiatedBanner)
      tcpOut.flush()

      if (!isLegacyRfb33(negotiatedBanner)) {
        val secCount = tcpIn.read()
        if (secCount < 0) throw IllegalStateException("EOF reading security types")
        if (secCount == 0) {
          val lenBytes = readExact(tcpIn, 4) ?: throw IllegalStateException("EOF reading reason len")
          val reasonLen = readU32(lenBytes, 0).coerceIn(0, 4096)
          val reasonBytes = readExact(tcpIn, reasonLen) ?: ByteArray(0)
          synchronized(writeLock) {
            writeWsFrame(wsOut, 0x02, byteArrayOf(0) + lenBytes + reasonBytes)
          }
          runCatching { tcpSocket.close() }
          runCatching { wsSocket.close() }
          return
        }

        val secTypes = readExact(tcpIn, secCount) ?: throw IllegalStateException("EOF reading security list")
        val typeList = secTypes.map { it.toInt() and 0xFF }
        val hasNone = typeList.contains(1)
        val hasVncAuth = typeList.contains(2)
        val hasVeNCrypt = typeList.contains(19)

        val shouldUseVeNCrypt =
          hasVeNCrypt && ((!hasNone && !hasVncAuth) || targetUser.isNotBlank() || !hasVncAuth)

        if (shouldUseVeNCrypt) {
          val negotiated =
            negotiateVeNCrypt(
              rawIn = tcpIn,
              rawOut = tcpOut,
              targetUser = targetUser,
              targetPass = targetPass,
              wsIn = wsIn,
              wsOut = wsOut,
              writeLock = writeLock,
            )
          tcpIn = negotiated.input
          tcpOut = negotiated.output
          tlsProtocol = negotiated.tlsProtocol
        } else {
          synchronized(writeLock) {
            writeWsFrame(wsOut, 0x02, byteArrayOf(secCount.toByte()) + secTypes)
          }
        }
      }
      tcpSocket.soTimeout = 0
    } catch (e: Throwable) {
      runCatching {
        if (!bannerSentToBrowser) {
          synchronized(writeLock) {
            writeWsFrame(wsOut, 0x02, "RFB 003.008\n".toByteArray(Charsets.US_ASCII))
          }
          readNextWsBinaryPayload(wsIn, wsOut, writeLock, 12)
        }
        sendRfbErrorAndClose(
          wsSocket = wsSocket,
          wsOut = wsOut,
          writeLock = writeLock,
          message = e.message ?: "RFB/TigerVNC handshake error",
        )
      }
      runCatching { tlsProtocol?.close() }
      runCatching { tcpSocket.close() }
      return
    }

    // TCP RFB (or BouncyCastle TLS VeNCrypt stream) -> WebSocket binary frames
    val tcpToWs =
      thread(isDaemon = true, name = "rfb-tcp-to-ws") {
        val buf = ByteArray(16384)
        try {
          while (!tcpSocket.isClosed && !wsSocket.isClosed) {
            val read = tcpIn.read(buf)
            if (read <= 0) break
            val payload = buf.copyOf(read)
            synchronized(writeLock) {
              writeWsFrame(wsOut, 0x02, payload)
            }
          }
        } catch (_: Throwable) {
        } finally {
          runCatching { wsSocket.close() }
          runCatching { tlsProtocol?.close() }
          runCatching { tcpSocket.close() }
        }
      }

    // WebSocket frames -> TCP RFB (or BouncyCastle TLS VeNCrypt stream)
    try {
      while (!wsSocket.isClosed && !tcpSocket.isClosed) {
        val frame = readWsFrame(wsIn) ?: break
        when (frame.opcode) {
          0x00, 0x01, 0x02 -> {
            tcpOut.write(frame.payload)
            tcpOut.flush()
          }
          0x08 -> { // Close
            synchronized(writeLock) {
              runCatching { writeWsFrame(wsOut, 0x08, ByteArray(0)) }
            }
            break
          }
          0x09 -> { // Ping -> Pong
            synchronized(writeLock) {
              runCatching { writeWsFrame(wsOut, 0x0A, frame.payload) }
            }
          }
        }
      }
    } catch (_: Throwable) {
    } finally {
      runCatching { tlsProtocol?.close() }
      runCatching { tcpSocket.close() }
      runCatching { wsSocket.close() }
      runCatching { tcpToWs.interrupt() }
    }
  }

  private fun sendRfbErrorAndClose(
    wsSocket: Socket,
    wsOut: OutputStream,
    writeLock: Any,
    message: String,
  ) {
    runCatching {
      val msgBytes = message.toByteArray(Charsets.UTF_8)
      val errFrame = ByteArray(5 + msgBytes.size)
      errFrame[0] = 0
      writeU32(errFrame, 1, msgBytes.size)
      System.arraycopy(msgBytes, 0, errFrame, 5, msgBytes.size)
      synchronized(writeLock) { writeWsFrame(wsOut, 0x02, errFrame) }
    }
    runCatching { wsSocket.close() }
  }

  private data class StreamBundle(
    val input: InputStream,
    val output: OutputStream,
    val tlsProtocol: TlsClientProtocol? = null,
  )

  private fun negotiateVeNCrypt(
    rawIn: InputStream,
    rawOut: OutputStream,
    targetUser: String,
    targetPass: String,
    wsIn: InputStream,
    wsOut: OutputStream,
    writeLock: Any,
  ): StreamBundle {
    // 1. Select Security Type 19 (VeNCrypt)
    rawOut.write(byteArrayOf(19))
    rawOut.flush()

    // 2. Server VeNCrypt version (e.g., 0.2) -> reply 0.2
    val ver = readExact(rawIn, 2) ?: throw IllegalStateException("VeNCrypt version EOF")
    if (ver[0].toInt() == 0 && (ver[1].toInt() and 0xFF) < 2) {
      throw IllegalStateException("Unsupported VeNCrypt ${ver[0]}.${ver[1]}")
    }
    rawOut.write(byteArrayOf(0, 2))
    rawOut.flush()

    // 3. Server ack (0 = OK)
    val ack = rawIn.read()
    if (ack != 0) throw IllegalStateException("VeNCrypt version rejected ($ack)")

    // 4. Read U8 subtype count + array of U32 big-endian subtypes
    val subCount = rawIn.read()
    if (subCount <= 0) throw IllegalStateException("No VeNCrypt subtypes advertised")
    val subBytes = readExact(rawIn, subCount * 4) ?: throw IllegalStateException("VeNCrypt subtypes EOF")
    val subTypes = (0 until subCount).map { idx -> readU32(subBytes, idx * 4) }

    val preferredOrder =
      if (targetUser.isNotBlank()) {
        listOf(262, 259, 256, 261, 258, 260, 257, 2, 1) // X509Plain, TLSPlain, Plain, X509Vnc, TLSVnc, X509None, TLSNone, VncAuth, None
      } else {
        listOf(261, 258, 260, 257, 262, 259, 256, 2, 1) // Prefer X509* over TLS_DH_anon for OpenSSL/GnuTLS SECLEVEL=2
      }
    val chosen =
      preferredOrder.firstOrNull { it in subTypes }
        ?: throw IllegalStateException("Unsupported TigerVNC VeNCrypt subtypes: ${subTypes.joinToString(",")}")

    val chosenBuf = ByteArray(4)
    writeU32(chosenBuf, 0, chosen)
    rawOut.write(chosenBuf)
    rawOut.flush()

    // 5. Subtype status (1 = OK in VeNCrypt 0.2)
    val subStatus = rawIn.read()
    if (subStatus != 1) throw IllegalStateException("TigerVNC VeNCrypt subtype $chosen rejected")

    var activeIn: InputStream = rawIn
    var activeOut: OutputStream = rawOut
    var tlsProto: TlsClientProtocol? = null

    // 6. Upgrade to TLS via BouncyCastle (supports both TLS_DH_anon_* for TLSVnc/TLSNone/TLSPlain and X509* incl. TLS 1.3)
    if (chosen in 257..262) {
      val allowAnon = chosen in listOf(257, 258, 259)
      val bcProto = TlsClientProtocol(rawIn, rawOut)
      val tlsClient = createVeNCryptTlsClient(allowAnon)

      bcProto.connect(tlsClient)
      activeIn = bcProto.inputStream
      activeOut = bcProto.outputStream
      tlsProto = bcProto
    }

    // 7. Bridge inner authentication cleanly with vnc_client.html
    when (chosen) {
      1, 257, 260 -> {
        // None / TLSNone / X509None -> tell browser secType = 1 (None)
        synchronized(writeLock) { writeWsFrame(wsOut, 0x02, byteArrayOf(1, 1)) }
        readNextWsBinaryPayload(wsIn, wsOut, writeLock, 1)
          ?: throw IllegalStateException("Client closed during TLSNone")
      }
      2, 258, 261 -> {
        // VncAuth / TLSVnc / X509Vnc -> tell browser secType = 2 (VNC DES Auth)
        synchronized(writeLock) { writeWsFrame(wsOut, 0x02, byteArrayOf(1, 2)) }
        readNextWsBinaryPayload(wsIn, wsOut, writeLock, 1)
          ?: throw IllegalStateException("Client closed during TLSVnc")
      }
      256, 259, 262 -> {
        // Plain / TLSPlain / X509Plain
        if (targetUser.isNotBlank() && targetPass.isNotBlank()) {
          val uBytes = targetUser.toByteArray(Charsets.UTF_8)
          val pBytes = targetPass.toByteArray(Charsets.UTF_8)
          val creds = ByteArray(8 + uBytes.size + pBytes.size)
          writeU32(creds, 0, uBytes.size)
          writeU32(creds, 4, pBytes.size)
          System.arraycopy(uBytes, 0, creds, 8, uBytes.size)
          System.arraycopy(pBytes, 0, creds, 8 + uBytes.size, pBytes.size)
          activeOut.write(creds)
          activeOut.flush()

          synchronized(writeLock) { writeWsFrame(wsOut, 0x02, byteArrayOf(1, 1)) }
          readNextWsBinaryPayload(wsIn, wsOut, writeLock, 1)
            ?: throw IllegalStateException("Client closed during TLSPlain")
        } else {
          // Synthetic secType 250 tells vnc_client.html to prompt for TigerVNC Username + Password
          synchronized(writeLock) { writeWsFrame(wsOut, 0x02, byteArrayOf(1, 250.toByte())) }
          readNextWsBinaryPayload(wsIn, wsOut, writeLock, 1)
            ?: throw IllegalStateException("Client closed during Plain prompt")
        }
      }
    }

    return StreamBundle(activeIn, activeOut, tlsProto)
  }

  private fun readNextWsBinaryPayload(
    wsIn: InputStream,
    wsOut: OutputStream,
    writeLock: Any,
    minBytes: Int,
  ): ByteArray? {
    val collected = ByteArrayOutputStream()
    while (collected.size() < minBytes) {
      val frame = readWsFrame(wsIn) ?: return null
      when (frame.opcode) {
        0x00, 0x01, 0x02 -> collected.write(frame.payload)
        0x08 -> {
          synchronized(writeLock) { runCatching { writeWsFrame(wsOut, 0x08, ByteArray(0)) } }
          return null
        }
        0x09 -> synchronized(writeLock) { runCatching { writeWsFrame(wsOut, 0x0A, frame.payload) } }
      }
    }
    return collected.toByteArray()
  }

  private fun readHttpHeader(input: InputStream): String? {
    val out = ByteArrayOutputStream()
    var prev3 = 0
    var prev2 = 0
    var prev1 = 0
    while (out.size() < 16384) {
      val b = input.read()
      if (b == -1) return null
      out.write(b)
      if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
        return out.toString(Charsets.UTF_8.name())
      }
      prev3 = prev2
      prev2 = prev1
      prev1 = b
    }
    return null
  }

  private fun parseQuery(query: String): Map<String, String> {
    if (query.isBlank()) return emptyMap()
    return query
      .split("&")
      .mapNotNull { pair ->
        val idx = pair.indexOf('=')
        if (idx <= 0) null
        else {
          val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
          val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
          k to v
        }
      }
      .toMap()
  }

  private data class WsFrame(val opcode: Int, val payload: ByteArray)

  private fun readWsFrame(input: InputStream): WsFrame? {
    val b0 = input.read()
    if (b0 == -1) return null
    val b1 = input.read()
    if (b1 == -1) return null

    val opcode = b0 and 0x0F
    val masked = (b1 and 0x80) != 0
    var len = (b1 and 0x7F).toLong()
    if (len == 126L) {
      val ext = readExact(input, 2) ?: return null
      len = (((ext[0].toInt() and 0xFF) shl 8) or (ext[1].toInt() and 0xFF)).toLong()
    } else if (len == 127L) {
      val ext = readExact(input, 8) ?: return null
      len = 0L
      for (i in 0 until 8) {
        len = (len shl 8) or (ext[i].toLong() and 0xFFL)
      }
    }
    if (len < 0 || len > 16 * 1024 * 1024) return null

    val maskKey = if (masked) (readExact(input, 4) ?: return null) else null
    val payload = readExact(input, len.toInt()) ?: return null
    if (maskKey != null) {
      for (i in payload.indices) {
        payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
      }
    }
    return WsFrame(opcode, payload)
  }

  private fun writeWsFrame(out: OutputStream, opcode: Int, payload: ByteArray) {
    out.write(0x80 or (opcode and 0x0F))
    val len = payload.size
    when {
      len <= 125 -> out.write(len)
      len <= 65535 -> {
        out.write(126)
        out.write((len ushr 8) and 0xFF)
        out.write(len and 0xFF)
      }
      else -> {
        out.write(127)
        for (shift in 56 downTo 0 step 8) {
          out.write((len.toLong() ushr shift).toInt() and 0xFF)
        }
      }
    }
    out.write(payload)
    out.flush()
  }

  private fun readExact(input: InputStream, count: Int): ByteArray? {
    val buf = ByteArray(count)
    var off = 0
    while (off < count) {
      val r = input.read(buf, off, count - off)
      if (r <= 0) return null
      off += r
    }
    return buf
  }

  private fun readU32(b: ByteArray, off: Int): Int =
    ((b[off].toInt() and 0xFF) shl 24) or
      ((b[off + 1].toInt() and 0xFF) shl 16) or
      ((b[off + 2].toInt() and 0xFF) shl 8) or
      (b[off + 3].toInt() and 0xFF)

  private fun writeU32(b: ByteArray, off: Int, value: Int) {
    b[off] = ((value ushr 24) and 0xFF).toByte()
    b[off + 1] = ((value ushr 16) and 0xFF).toByte()
    b[off + 2] = ((value ushr 8) and 0xFF).toByte()
    b[off + 3] = (value and 0xFF).toByte()
  }

  companion object {
    fun parseRfbVersionCode(banner: ByteArray): Int {
      val s = String(banner, Charsets.US_ASCII).trim()
      val body = s.removePrefix("RFB ").trim()
      val major = body.substringBefore('.', "").toIntOrNull() ?: return 3008
      val minor = body.substringAfter('.', "").toIntOrNull() ?: return 3008
      return major * 1000 + minor
    }

    fun isLegacyRfb33(banner: ByteArray): Boolean = parseRfbVersionCode(banner) < 3007

    /**
     * Builds the BouncyCastle TLS client used for TigerVNC VeNCrypt (both TLS_DH_anon and X509),
     * accepting GnuTLS-generated custom DH parameters without failing RFC named-group checks, and
     * supporting TLS 1.3 + TLS 1.2 + ChaCha20 for X509 servers.
     */
    fun createVeNCryptTlsClient(allowAnon: Boolean): DefaultTlsClient {
      return object : DefaultTlsClient(BcTlsCrypto(SecureRandom())) {
        override fun getSupportedVersions(): Array<ProtocolVersion> {
          return if (allowAnon) {
            arrayOf(ProtocolVersion.TLSv12, ProtocolVersion.TLSv11, ProtocolVersion.TLSv10)
          } else {
            arrayOf(
              ProtocolVersion.TLSv13,
              ProtocolVersion.TLSv12,
              ProtocolVersion.TLSv11,
              ProtocolVersion.TLSv10,
            )
          }
        }

        override fun getSupportedCipherSuites(): IntArray {
          return if (allowAnon) {
            intArrayOf(
              CipherSuite.TLS_DH_anon_WITH_AES_256_GCM_SHA384,
              CipherSuite.TLS_DH_anon_WITH_AES_128_GCM_SHA256,
              CipherSuite.TLS_DH_anon_WITH_AES_256_CBC_SHA256,
              CipherSuite.TLS_DH_anon_WITH_AES_128_CBC_SHA256,
              CipherSuite.TLS_DH_anon_WITH_AES_256_CBC_SHA,
              CipherSuite.TLS_DH_anon_WITH_AES_128_CBC_SHA,
              CipherSuite.TLS_ECDH_anon_WITH_AES_256_CBC_SHA,
              CipherSuite.TLS_ECDH_anon_WITH_AES_128_CBC_SHA,
              CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,
              CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,
              CipherSuite.TLS_DHE_RSA_WITH_AES_256_GCM_SHA384,
              CipherSuite.TLS_DHE_RSA_WITH_AES_128_GCM_SHA256,
              CipherSuite.TLS_RSA_WITH_AES_256_CBC_SHA,
              CipherSuite.TLS_RSA_WITH_AES_128_CBC_SHA,
            )
          } else {
            intArrayOf(
              CipherSuite.TLS_AES_256_GCM_SHA384,
              CipherSuite.TLS_AES_128_GCM_SHA256,
              CipherSuite.TLS_CHACHA20_POLY1305_SHA256,
              CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,
              CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,
              CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,
              CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,
              CipherSuite.TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256,
              CipherSuite.TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256,
              CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA384,
              CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256,
              CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA,
              CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA,
              CipherSuite.TLS_DHE_RSA_WITH_AES_256_GCM_SHA384,
              CipherSuite.TLS_DHE_RSA_WITH_AES_128_GCM_SHA256,
              CipherSuite.TLS_DHE_RSA_WITH_AES_256_CBC_SHA,
              CipherSuite.TLS_DHE_RSA_WITH_AES_128_CBC_SHA,
              CipherSuite.TLS_RSA_WITH_AES_256_GCM_SHA384,
              CipherSuite.TLS_RSA_WITH_AES_128_GCM_SHA256,
              CipherSuite.TLS_RSA_WITH_AES_256_CBC_SHA,
              CipherSuite.TLS_RSA_WITH_AES_128_CBC_SHA,
            )
          }
        }

        override fun getDHGroupVerifier(): TlsDHGroupVerifier = TlsDHGroupVerifier { _ -> true }

        override fun getAuthentication(): TlsAuthentication {
          return object : TlsAuthentication {
            override fun notifyServerCertificate(serverCertificate: TlsServerCertificate?) = Unit

            override fun getClientCredentials(
              certificateRequest: CertificateRequest?
            ): TlsCredentials? = null
          }
        }
      }
    }

    /**
     * Parses inputs like "192.168.1.50:1", "vnc://desktop.local:5901", "10.0.0.2::5902",
     * or bare VNC display numbers (< 100 -> 5900 + display) cleanly.
     */
    fun parseVncHostAndPort(rawHost: String, rawPort: Int = 5900): Pair<String, Int> {
      var h = rawHost.trim()
      if (h.startsWith("vnc://", ignoreCase = true)) h = h.substring(6)
      if (h.startsWith("tigervnc://", ignoreCase = true)) h = h.substring(11)
      h = h.substringBefore('/')

      var resolvedPort = rawPort
      if (h.startsWith("[")) {
        val closeBracket = h.indexOf(']')
        if (closeBracket > 0) {
          val after = h.substring(closeBracket + 1)
          h = h.substring(1, closeBracket)
          val portPart = after.trimStart(':')
          portPart.toIntOrNull()?.let { resolvedPort = it }
        }
      } else {
        val colonCount = h.count { it == ':' }
        if (colonCount == 1) {
          val idx = h.indexOf(':')
          val maybePort = h.substring(idx + 1).toIntOrNull()
          if (maybePort != null) {
            h = h.substring(0, idx)
            resolvedPort = maybePort
          }
        } else if (colonCount == 2 && h.contains("::")) {
          val idx = h.indexOf("::")
          val maybePort = h.substring(idx + 2).toIntOrNull()
          if (maybePort != null) {
            h = h.substring(0, idx)
            resolvedPort = maybePort
          }
        }
      }

      if (resolvedPort in 0..99) {
        resolvedPort += 5900
      } else if (resolvedPort <= 0 || resolvedPort > 65535) {
        resolvedPort = 5900
      }

      return h.trim() to resolvedPort
    }
  }
}
