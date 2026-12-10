package com.example

import android.view.KeyEvent
import com.example.apollo.ApolloArtemisClient
import com.example.apollo.ApolloCertIdentity
import com.example.apollo.ApolloKeyMap
import com.example.apollo.ApolloStreamSession
import com.example.hand.XrHandTracker
import com.example.model.AnchorMode
import com.example.model.HandPoint
import com.example.model.OpticalMode
import com.example.model.OrientationLockMode
import com.example.model.SpatialPose
import com.example.model.SpatialStageMetrics
import com.example.model.SpatialWindow
import com.example.model.VncConnectionMode
import com.example.model.WindowKind
import com.example.model.WorkspaceSettings
import com.example.oracle.OracleAiRepository
import com.example.oracle.ParsedVoiceCommand
import com.example.viewmodel.SpatialWorkspaceViewModel
import com.example.vnc.LocalDemoRfbServer
import com.example.vnc.LocalVncBridgeServer
import com.example.webrtc.ParsedSignalingMessage
import com.example.webrtc.WebRtcSession
import org.bouncycastle.tls.CipherSuite
import org.bouncycastle.tls.DefaultTlsServer
import org.bouncycastle.tls.ProtocolVersion
import org.bouncycastle.tls.TlsClientProtocol
import org.bouncycastle.tls.TlsServerProtocol
import org.bouncycastle.tls.crypto.DHGroup
import org.bouncycastle.tls.crypto.TlsDHConfig
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

class ExampleUnitTest {

  @Test
  fun `local rfb server sends valid RFB 3_8 protocol banner`() {
    val server = LocalDemoRfbServer()
    try {
      val port = server.start()
      assertTrue(port > 0)
      Socket("127.0.0.1", port).use { sock ->
        sock.soTimeout = 3000
        val input = BufferedInputStream(sock.getInputStream())
        val banner = ByteArray(12)
        var read = 0
        while (read < 12) {
          val r = input.read(banner, read, 12 - read)
          if (r <= 0) break
          read += r
        }
        assertEquals("RFB 003.008\n", String(banner, Charsets.US_ASCII))
      }
    } finally {
      server.stop()
    }
  }

  @Test
  fun `tigervnc host and display port parser normalizes vnc uris and display numbers`() {
    assertEquals("192.168.1.50" to 5901, LocalVncBridgeServer.parseVncHostAndPort("192.168.1.50:1", 5900))
    assertEquals("desktop.local" to 5902, LocalVncBridgeServer.parseVncHostAndPort("vnc://desktop.local:5902", 5900))
    assertEquals("10.0.0.5" to 5903, LocalVncBridgeServer.parseVncHostAndPort("10.0.0.5::5903", 5900))
    assertEquals("192.168.1.10" to 5904, LocalVncBridgeServer.parseVncHostAndPort("192.168.1.10", 4))
    assertEquals("::1" to 5905, LocalVncBridgeServer.parseVncHostAndPort("[::1]:5", 5900))
  }

  @Test
  fun `apollo cert identity generates valid self-signed X509 v3 PEM KeyUsage EKU and RSA signature`() {
    val identity = ApolloCertIdentity.createNew("AABBCCDDEEFF0011")
    assertEquals("AABBCCDDEEFF0011", identity.uniqueId)
    assertTrue(identity.certPem.startsWith("-----BEGIN CERTIFICATE-----"))
    assertTrue(identity.certPem.trim().endsWith("-----END CERTIFICATE-----"))
    assertTrue(identity.certSignatureBytes.isNotEmpty())
    assertTrue(identity.hasClientAuthExtensions)
    assertTrue(identity.certificate.keyUsage?.get(0) == true) // digitalSignature
    assertTrue(identity.certificate.keyUsage?.get(2) == true) // keyEncipherment
    assertTrue(identity.certificate.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.2") == true)
    identity.certificate.verify(identity.certificate.publicKey)
    val signed = identity.signSha256WithRsa(byteArrayOf(1, 2, 3, 4))
    assertTrue(signed.size >= 256)
  }

  @Test
  fun `apollo mTLS socket factory presents client cert even when server sends unrelated acceptedIssuers`() {
    val serverIdentity = ApolloCertIdentity.createNew("1111222233334444")
    val unrelatedCa = ApolloCertIdentity.createNew("5555666677778888").certificate
    val clientIdentity = ApolloCertIdentity.createNew("AABBCCDDEEFF0011")

    val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
      load(null, null)
      setKeyEntry("server", serverIdentity.privateKey, CharArray(0), arrayOf(serverIdentity.certificate))
    }
    val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
      init(ks, CharArray(0))
    }

    val capturedClientCert = AtomicReference<X509Certificate?>()
    val serverTrust = arrayOf<TrustManager>(
      object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
          capturedClientCert.set(chain?.firstOrNull())
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        // Deliberately advertise a different CA DN so KeyManagerFactory would omit self-signed certs
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf(unrelatedCa)
      }
    )

    val serverCtx = SSLContext.getInstance("TLS").apply {
      init(kmf.keyManagers, serverTrust, SecureRandom())
    }
    val serverSock = (serverCtx.serverSocketFactory.createServerSocket(0, 4, InetAddress.getByName("127.0.0.1")) as SSLServerSocket).apply {
      needClientAuth = true
    }

    var serverErr: Throwable? = null
    val serverThread = thread(isDaemon = true) {
      try {
        (serverSock.accept() as SSLSocket).use { s ->
          s.soTimeout = 5000
          s.startHandshake()
          s.outputStream.write("PAIRED".toByteArray(Charsets.US_ASCII))
          s.outputStream.flush()
        }
      } catch (t: Throwable) {
        serverErr = t
      } finally {
        runCatching { serverSock.close() }
      }
    }

    val (clientFactory, _) = clientIdentity.createMutualTlsSocketFactory()
    (clientFactory.createSocket("127.0.0.1", serverSock.localPort) as SSLSocket).use { cs ->
      cs.soTimeout = 5000
      cs.startHandshake()
      val buf = ByteArray(6)
      val read = cs.inputStream.read(buf)
      assertEquals(6, read)
      assertEquals("PAIRED", String(buf, Charsets.US_ASCII))
    }

    serverThread.join(4000)
    assertEquals(null, serverErr)
    assertEquals(clientIdentity.certificate, capturedClientCert.get())
  }

  @Test
  fun `apollo applist xml parser extracts app IDs titles and HDR flags`() {
    val xml = """
      <root status_code="200">
        <App>
          <IsHdrSupported>1</IsHdrSupported>
          <AppTitle>Desktop (Virtual Display)</AppTitle>
          <ID>881448767</ID>
        </App>
        <App>
          <IsHdrSupported>0</IsHdrSupported>
          <AppTitle>Steam Big Picture</AppTitle>
          <ID>192837465</ID>
        </App>
      </root>
    """.trimIndent()

    val entries = ApolloArtemisClient.parseAppListEntriesXml(xml)
    assertEquals(2, entries.size)
    assertEquals(881448767, entries[0].id)
    assertEquals("Desktop (Virtual Display)", entries[0].title)
    assertTrue(entries[0].isHdrSupported)
    assertEquals(192837465, entries[1].id)
    assertEquals("Steam Big Picture", entries[1].title)
    assertFalse(entries[1].isHdrSupported)
  }

  @Test
  fun `apollo rtsp transport parser and keycode map resolve ports and windows VK codes`() {
    assertEquals(
      47998,
      ApolloStreamSession.parseServerPortFromTransport("unicast;server_port=47998-47999"),
    )
    assertEquals(0x41, ApolloKeyMap.androidKeyCodeToWindowsVk(KeyEvent.KEYCODE_A))
    assertEquals(0x0D, ApolloKeyMap.androidKeyCodeToWindowsVk(KeyEvent.KEYCODE_ENTER))
    assertEquals(0x70, ApolloKeyMap.androidKeyCodeToWindowsVk(KeyEvent.KEYCODE_F1))
    assertEquals(0x41 to true, ApolloKeyMap.charToWindowsVk('A'))
    assertEquals(0x41 to false, ApolloKeyMap.charToWindowsVk('a'))
  }

  @Test
  fun `optical settings support x y both and vr modes`() {
    val xOnly = WorkspaceSettings(opticalMode = OpticalMode.HUD, flipXAxis = true, flipYAxis = false)
    val yOnly = WorkspaceSettings(opticalMode = OpticalMode.HUD, flipXAxis = false, flipYAxis = true)
    val both = WorkspaceSettings(opticalMode = OpticalMode.HUD, flipXAxis = true, flipYAxis = true)
    val vr = WorkspaceSettings(opticalMode = OpticalMode.VR)

    assertTrue(xOnly.flipXAxis && !xOnly.flipYAxis)
    assertTrue(!yOnly.flipXAxis && yOnly.flipYAxis)
    assertTrue(both.flipXAxis && both.flipYAxis)
    assertEquals(OpticalMode.VR, vr.opticalMode)

    val win = SpatialWindow(id = "w1", title = "VNC", kind = WindowKind.VNC_BROWSER)
    assertEquals(WindowKind.VNC_BROWSER, win.kind)
  }

  @Test
  fun `workspace defaults to auto-rotate world anchor and 6dof pose`() {
    val defaults = WorkspaceSettings()
    assertEquals(OrientationLockMode.AUTO_ROTATE, defaults.orientationLockMode)
    assertEquals(AnchorMode.WORLD, defaults.anchorMode)

    val pose = SpatialPose(yawDeg = 10f, pitchDeg = -5f, txMeters = 0.2f, tyMeters = -0.1f, tzMeters = 0.35f, hasSensor = true, has6DofAccel = true)
    assertEquals(0.35f, pose.tzMeters, 0.0001f)
    assertTrue(pose.has6DofAccel)
  }

  @Test
  fun `apollo serverinfo xml parser extracts host status and pair state`() {
    val xml = """
      <root status_code="200">
        <hostname>APOLLO-RIG</hostname>
        <PairStatus>1</PairStatus>
        <currentgame>1042</currentgame>
        <state>SUNSHINE_SERVER_BUSY</state>
        <HttpsPort>47984</HttpsPort>
      </root>
    """.trimIndent()

    val status = ApolloArtemisClient.parseServerInfoXml(xml, "192.168.1.50", webPort = 47990)
    assertTrue(status.online)
    assertEquals("APOLLO-RIG", status.hostname)
    assertEquals(true, status.pairStatus)
    assertEquals(1042, status.currentGameId)
    assertEquals("SUNSHINE_SERVER_BUSY", status.stateText)
    assertEquals(47984, status.httpsPort)
    assertEquals(47990, status.webPort)
  }

  @Test
  fun `lan and tailscale host scoping identifies private hosts safely`() {
    assertTrue(ApolloArtemisClient.isPrivateOrLanHost("192.168.1.25"))
    assertTrue(ApolloArtemisClient.isPrivateOrLanHost("10.0.0.4"))
    assertTrue(ApolloArtemisClient.isPrivateOrLanHost("100.88.12.9"))
    assertTrue(ApolloArtemisClient.isPrivateOrLanHost("desktop.tailnet.ts.net"))
    assertTrue(ApolloArtemisClient.isPrivateOrLanHost("apollo.local"))
    assertTrue(ApolloArtemisClient.isPrivateOrLanHost("gaming-pc"))
    assertTrue(ApolloArtemisClient.isPrivateOrLanHost("APOLLO-HOST"))
    assertFalse(ApolloArtemisClient.isPrivateOrLanHost("example.com"))
    assertFalse(ApolloArtemisClient.isPrivateOrLanHost("8.8.8.8"))

    val apolloWin =
      SpatialWindow(
        id = "ap1",
        title = "Apollo • Rig",
        kind = WindowKind.APOLLO_ARTEMIS,
        vncMode = VncConnectionMode.APOLLO_ARTEMIS,
        vncHost = "192.168.1.50",
        vncUsername = "admin",
        apolloWebPort = 47990,
        allowSelfSignedLanSsl = true,
      )
    assertEquals(WindowKind.APOLLO_ARTEMIS, apolloWin.kind)
    assertTrue(apolloWin.allowSelfSignedLanSsl)
    assertEquals("admin", apolloWin.vncUsername)
  }

  @Test
  fun `tigervnc vencrypt tls_dh_anon succeeds with non-rfc custom dh parameters`() {
    // 1024-bit custom safe-like prime (explicitly NOT an RFC named FFDHE/Oakley group)
    val customP = BigInteger(
      "DDA1543F6D70CEE12B1497331D8C496215E6284F2A336E1617D1567891A2B3C5" +
        "7E4D3C2B1A09F8E7D6C5B4A39281706F5E4D3C2B1A09F8E7D6C5B4A39281706F" +
        "123456789ABCDEF0FEDCBA987654321000112233445566778899AABBCCDDEEFF" +
        "102030405060708090A0B0C0D0E0F0112233445566778899AABBCCDDEEFF00AB",
      16,
    )
    val customGroup = DHGroup(customP, null, BigInteger.valueOf(2), 0)

    val ss = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    var serverErr: Throwable? = null
    val serverThread =
      thread(isDaemon = true) {
        try {
          ss.accept().use { s ->
            val proto = TlsServerProtocol(s.getInputStream(), s.getOutputStream())
            val tlsServer =
              object : DefaultTlsServer(BcTlsCrypto(SecureRandom())) {
                override fun getSupportedVersions(): Array<ProtocolVersion> =
                  arrayOf(ProtocolVersion.TLSv12)

                override fun getSupportedCipherSuites(): IntArray =
                  intArrayOf(CipherSuite.TLS_DH_anon_WITH_AES_256_GCM_SHA384)

                override fun getDHConfig(): TlsDHConfig = TlsDHConfig(customGroup)
              }
            proto.accept(tlsServer)
            val reply = "RFB_OK".toByteArray(Charsets.US_ASCII)
            proto.outputStream.write(reply)
            proto.outputStream.flush()
            proto.close()
          }
        } catch (t: Throwable) {
          serverErr = t
        } finally {
          runCatching { ss.close() }
        }
      }

    Socket("127.0.0.1", ss.localPort).use { client ->
      client.soTimeout = 5000
      val bcProto = TlsClientProtocol(client.getInputStream(), client.getOutputStream())
      bcProto.connect(LocalVncBridgeServer.createVeNCryptTlsClient(allowAnon = true))
      val buf = ByteArray(6)
      val read = bcProto.inputStream.read(buf)
      assertEquals(6, read)
      assertEquals("RFB_OK", String(buf, Charsets.US_ASCII))
      bcProto.close()
    }
    serverThread.join(4000)
    assertEquals(null, serverErr)
  }

  @Test
  fun `apollo rtsp describe parser extracts ping payloads and ports`() {
    val sdp = """
      v=0
      m=video 47998 RTP/AVP 96
      a=x-nv-video[0].pingPayload:A1B2C3D4E5F6G7H8
      m=control 47999 ENet 0
      a=x-ss-control[0].pingPayload:CTRL998877665544
      a=x-ss-general.featureFlags:33
    """.trimIndent()

    val info = ApolloStreamSession.parseDescribeSdp(sdp)
    assertEquals("A1B2C3D4E5F6G7H8", info.videoPingPayload)
    assertEquals("CTRL998877665544", info.controlPingPayload)
    assertEquals(47998, info.videoPortOverride)
    assertEquals(47999, info.controlPortOverride)
  }

  @Test
  fun `apollo enet parser handles both 2-byte and 4-byte headers on VERIFY_CONNECT`() {
    // 2-byte ENet header (peer=0x0001, no SENT_TIME flag 0x8000) + VERIFY_CONNECT (cmd=0x83, 44 bytes)
    val pkt2 = ByteBuffer.allocate(2 + 44).order(ByteOrder.BIG_ENDIAN).apply {
      putShort(0x0001)
      put(0x83.toByte()) // VERIFY_CONNECT | ACK
      put(0xFF.toByte())
      putShort(7) // seq
      putShort(42) // assigned peerID
      put(2) // incomingSessionID = 2
      put(1) // outgoingSessionID = 1
      for (i in 0 until 9) putInt(0)
    }.array()

    val parsed2 = ApolloStreamSession.parseEnetCommands(pkt2, pkt2.size)
    assertEquals(null, parsed2.sentTime)
    assertEquals(1, parsed2.commands.size)
    assertEquals(3, parsed2.commands[0].command)
    assertEquals(42, parsed2.commands[0].verifyPeerId)
    assertEquals(2, parsed2.commands[0].verifyOutgoingSession)

    // 4-byte ENet header (0x8001 has SENT_TIME flag) + VERIFY_CONNECT
    val pkt4 = ByteBuffer.allocate(4 + 44).order(ByteOrder.BIG_ENDIAN).apply {
      putShort(0x8001.toShort())
      putShort(0x1234)
      put(0x83.toByte())
      put(0xFF.toByte())
      putShort(8)
      putShort(99)
      put(3)
      put(0)
      for (i in 0 until 9) putInt(0)
    }.array()

    val parsed4 = ApolloStreamSession.parseEnetCommands(pkt4, pkt4.size)
    assertEquals(0x1234, parsed4.sentTime)
    assertEquals(1, parsed4.commands.size)
    assertEquals(3, parsed4.commands[0].command)
    assertEquals(99, parsed4.commands[0].verifyPeerId)
    assertEquals(3, parsed4.commands[0].verifyOutgoingSession)
  }

  @Test
  fun `hand landmark mapping preserves spread near edges without false corner pinch`() {
    // Portrait frame (3:4) in tall screen (9:16), open thumb & index both past left crop border
    val frameAspect = 0.75f
    val viewAspect = 9f / 16f
    val wrist = XrHandTracker.mapFramePoint(0.20f, 0.56f, 0f, frameAspect, viewAspect)
    val middleMcp = XrHandTracker.mapFramePoint(0.19f, 0.42f, 0f, frameAspect, viewAspect)
    val thumb = XrHandTracker.mapFramePoint(0.08f, 0.44f, 0f, frameAspect, viewAspect)
    val index = XrHandTracker.mapFramePoint(0.13f, 0.36f, 0f, frameAspect, viewAspect)

    // Pre-clamping used to force both x values < 0f to 0f; unclamped mapping keeps true spread
    assertTrue(thumb.x < 0f && index.x < 0f)
    val handScale = kotlin.math.hypot(wrist.x - middleMcp.x, wrist.y - middleMcp.y)
    val pinchRatio = XrHandTracker.computePinchRatio(thumb, index, handScale)
    assertTrue("Expected non-pinch ratio > 0.65f, got $pinchRatio", pinchRatio > 0.65f)
  }

  @Test
  fun `hand plausibility filter rejects low confidence tiny blobs and off-crop corners`() {
    fun makeRawHand(cx: Float, cy: Float, scale: Float): List<HandPoint> {
      val pts = MutableList(21) { HandPoint(cx, cy) }
      pts[0] = HandPoint(cx, cy + scale) // wrist
      pts[4] = HandPoint(cx - scale * 0.25f, cy - scale * 0.1f) // thumb
      pts[8] = HandPoint(cx + scale * 0.25f, cy - scale * 0.2f) // index
      pts[9] = HandPoint(cx, cy) // middleMcp
      return pts
    }

    val validRaw = makeRawHand(0.50f, 0.50f, 0.14f)
    val validMapped = validRaw.map { XrHandTracker.mapFramePoint(it.x, it.y, 0f, 0.75f, 9f / 16f) }
    assertTrue(XrHandTracker.isPlausibleHand(validRaw, validMapped, 0.85f))

    // Low handedness confidence (background false detection)
    assertFalse(XrHandTracker.isPlausibleHand(validRaw, validMapped, 0.42f))

    // Tiny noise blob (< 0.042 raw scale)
    val tinyRaw = makeRawHand(0.50f, 0.50f, 0.02f)
    val tinyMapped = tinyRaw.map { XrHandTracker.mapFramePoint(it.x, it.y, 0f, 0.75f, 9f / 16f) }
    assertFalse(XrHandTracker.isPlausibleHand(tinyRaw, tinyMapped, 0.90f))

    // Corner-pinned edge detection outside viewport crop
    val edgeRaw = makeRawHand(0.08f, 0.08f, 0.10f)
    val edgeMapped = edgeRaw.map { XrHandTracker.mapFramePoint(it.x, it.y, 0f, 0.75f, 9f / 16f) }
    assertFalse(XrHandTracker.isPlausibleHand(edgeRaw, edgeMapped, 0.90f))
  }

  @Test
  fun `xr hand drag delta matches viewport axes without upward Y inversion`() {
    // Moving hand right (+dx) and down (+dy) -> positive yaw (right) and negative pitch (down)
    val (yawRightDown, pitchRightDown) = XrHandTracker.normDeltaToAnchorDeg(0.10f, 0.10f)
    assertTrue(yawRightDown > 0f)
    assertTrue(pitchRightDown < 0f)
    assertEquals(SpatialStageMetrics.FOV_H_DEG * 0.10f, yawRightDown, 0.01f)
    assertEquals(-SpatialStageMetrics.FOV_V_DEG * 0.10f, pitchRightDown, 0.01f)

    // Moving hand up (-dy) -> positive pitch (moves window up)
    val (_, pitchUp) = XrHandTracker.normDeltaToAnchorDeg(0f, -0.10f)
    assertEquals(SpatialStageMetrics.FOV_V_DEG * 0.10f, pitchUp, 0.01f)
  }

  @Test
  fun `bottom-right corner resize expands window while keeping top-left anchored`() {
    val win = SpatialWindow(id = "w_resize", title = "Test", kind = WindowKind.VNC_BROWSER)
    val viewportW = 1080f
    val viewportH = 2160f
    val density = 3f
    val stageScale = SpatialStageMetrics.AR_STAGE_SCALE
    val pxPerDegX = viewportW / SpatialStageMetrics.FOV_H_DEG
    val pxPerDegY = viewportH / SpatialStageMetrics.FOV_V_DEG

    val oldWidthPx = (win.customWidthDp ?: win.sizePreset.widthDp) * stageScale * density
    val oldHeightPx = (win.customHeightDp ?: win.sizePreset.heightDp) * stageScale * density
    val oldTopLeftX = (viewportW / 2f + win.yawAnchorDeg * pxPerDegX) - oldWidthPx / 2f
    val oldTopLeftY = (viewportH / 2f - win.pitchAnchorDeg * pxPerDegY) - oldHeightPx / 2f

    val updated =
      SpatialWorkspaceViewModel.computeCornerResizeUpdate(
        window = win,
        deltaPxX = 120f,
        deltaPxY = 90f,
        viewportWidthPx = viewportW,
        viewportHeightPx = viewportH,
        density = density,
        opticalMode = OpticalMode.NORMAL,
        trackingActive = false,
        poseTzMeters = 0f,
      )

    val newWidthPx = updated.customWidthDp!! * stageScale * density
    val newHeightPx = updated.customHeightDp!! * stageScale * density
    assertEquals(oldWidthPx + 120f, newWidthPx, 0.25f)
    assertEquals(oldHeightPx + 90f, newHeightPx, 0.25f)

    val newTopLeftX = (viewportW / 2f + updated.yawAnchorDeg * pxPerDegX) - newWidthPx / 2f
    val newTopLeftY = (viewportH / 2f - updated.pitchAnchorDeg * pxPerDegY) - newHeightPx / 2f
    assertEquals(oldTopLeftX, newTopLeftX, 0.25f)
    assertEquals(oldTopLeftY, newTopLeftY, 0.25f)
  }

  @Test
  fun `rfb banner version parser distinguishes RFB 3_3 from 3_8 and 4_0 and 5_0`() {
    assertTrue(LocalVncBridgeServer.isLegacyRfb33("RFB 003.003\n".toByteArray(Charsets.US_ASCII)))
    assertFalse(LocalVncBridgeServer.isLegacyRfb33("RFB 003.007\n".toByteArray(Charsets.US_ASCII)))
    assertFalse(LocalVncBridgeServer.isLegacyRfb33("RFB 003.008\n".toByteArray(Charsets.US_ASCII)))
    assertFalse(LocalVncBridgeServer.isLegacyRfb33("RFB 004.000\n".toByteArray(Charsets.US_ASCII)))
    assertFalse(LocalVncBridgeServer.isLegacyRfb33("RFB 005.000\n".toByteArray(Charsets.US_ASCII)))
    assertEquals(5000, LocalVncBridgeServer.parseRfbVersionCode("RFB 005.000\n".toByteArray(Charsets.US_ASCII)))
  }

  @Test
  fun `tigervnc vencrypt x509 client completes TLS 1_3 handshake cleanly`() {
    val serverIdentity = ApolloCertIdentity.createNew("DEAD11223344BEEF")
    val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
      load(null, null)
      setKeyEntry("server", serverIdentity.privateKey, CharArray(0), arrayOf(serverIdentity.certificate))
    }
    val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
      init(ks, CharArray(0))
    }
    val ctx = SSLContext.getInstance("TLSv1.3").apply {
      init(kmf.keyManagers, null, SecureRandom())
    }
    val ss = (ctx.serverSocketFactory.createServerSocket(0, 4, InetAddress.getByName("127.0.0.1")) as SSLServerSocket).apply {
      enabledProtocols = arrayOf("TLSv1.3")
    }

    var serverErr: Throwable? = null
    val serverThread = thread(isDaemon = true) {
      try {
        (ss.accept() as SSLSocket).use { s ->
          s.soTimeout = 5000
          s.startHandshake()
          s.outputStream.write("X509OK".toByteArray(Charsets.US_ASCII))
          s.outputStream.flush()
        }
      } catch (t: Throwable) {
        serverErr = t
      } finally {
        runCatching { ss.close() }
      }
    }

    Socket("127.0.0.1", ss.localPort).use { client ->
      client.soTimeout = 5000
      val bcProto = TlsClientProtocol(client.getInputStream(), client.getOutputStream())
      bcProto.connect(LocalVncBridgeServer.createVeNCryptTlsClient(allowAnon = false))
      val buf = ByteArray(6)
      val read = bcProto.inputStream.read(buf)
      assertEquals(6, read)
      assertEquals("X509OK", String(buf, Charsets.US_ASCII))
      bcProto.close()
    }
    serverThread.join(4000)
    assertEquals(null, serverErr)
  }

  @Test
  fun `apollo launchOrResume succeeds with fresh SSLContext and falls back to TLS 1_2 on TLS 1_3 failure`() {
    val serverIdentity = ApolloCertIdentity.createNew("2222333344445555")
    val clientIdentity = ApolloCertIdentity.createNew("AABBCCDDEEFF0011")

    val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
      load(null, null)
      setKeyEntry("server", serverIdentity.privateKey, CharArray(0), arrayOf(serverIdentity.certificate))
    }
    val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
      init(ks, CharArray(0))
    }
    val trustAllClient = arrayOf<TrustManager>(
      object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
      }
    )
    val serverCtx = SSLContext.getInstance("TLS").apply {
      init(kmf.keyManagers, trustAllClient, SecureRandom())
    }
    val ss = (serverCtx.serverSocketFactory.createServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) as SSLServerSocket).apply {
      needClientAuth = true
    }

    var launchCount = 0
    val serverThread = thread(isDaemon = true) {
      try {
        // Expect: 1) /serverinfo (TLSv1.3 ok), 2) /launch attempt #1 (simulate TLSv1.3 abort), 3) /launch retry (forceTLSv1.2 ok)
        repeat(3) {
          val sock = (ss.accept() as SSLSocket)
          sock.use { s ->
            s.soTimeout = 5000
            s.startHandshake()
            val reader = s.inputStream.bufferedReader()
            val reqLine = reader.readLine().orEmpty()
            while (true) {
              val h = reader.readLine() ?: break
              if (h.isEmpty()) break
            }
            if (reqLine.startsWith("GET /serverinfo")) {
              val xml = "<root status_code=\"200\"><PairStatus>1</PairStatus><currentgame>0</currentgame></root>"
              val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/xml\r\nContent-Length: ${xml.length}\r\nConnection: close\r\n\r\n$xml"
              s.outputStream.write(resp.toByteArray(Charsets.UTF_8))
              s.outputStream.flush()
            } else if (reqLine.startsWith("GET /launch")) {
              launchCount++
              if (s.session.protocol != "TLSv1.2" && launchCount == 1) {
                // Close abruptly before HTTP response to simulate TLS 1.3 read/alert failure
                return@use
              }
              val xml = "<root status_code=\"200\"><sessionUrl0>rtsp://127.0.0.1:48010</sessionUrl0></root>"
              val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/xml\r\nContent-Length: ${xml.length}\r\nConnection: close\r\n\r\n$xml"
              s.outputStream.write(resp.toByteArray(Charsets.UTF_8))
              s.outputStream.flush()
            }
          }
        }
      } catch (_: Throwable) {
      } finally {
        runCatching { ss.close() }
      }
    }

    val res = ApolloArtemisClient.launchOrResumeApolloApp(
      identity = clientIdentity,
      host = "127.0.0.1",
      httpsPort = ss.localPort,
      appId = 1,
    )
    serverThread.join(4000)
    assertTrue("Expected launch success after TLSv1.2 fallback, got: ${res.errorMessage}", res.success)
    assertEquals("rtsp://127.0.0.1:48010", res.rtspUrl)
  }

  @Test
  fun `apollo launch uses corever=0 and cancels stale rtspenc resume sessions`() {
    val serverIdentity = ApolloCertIdentity.createNew("3333444455556666")
    val clientIdentity = ApolloCertIdentity.createNew("AABBCCDDEEFF0011")

    val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
      load(null, null)
      setKeyEntry("server", serverIdentity.privateKey, CharArray(0), arrayOf(serverIdentity.certificate))
    }
    val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
      init(ks, CharArray(0))
    }
    val trustAllClient = arrayOf<TrustManager>(
      object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
      }
    )
    val serverCtx = SSLContext.getInstance("TLS").apply {
      init(kmf.keyManagers, trustAllClient, SecureRandom())
    }
    val ss = (serverCtx.serverSocketFactory.createServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) as SSLServerSocket).apply {
      needClientAuth = true
    }

    var observedLaunchCorever: String? = null
    var cancelCalled = false
    val serverThread = thread(isDaemon = true) {
      try {
        // 1) /serverinfo -> currentgame=1, 2) /resume -> stale rtspenc://, 3) /cancel, 4) /launch -> corever=0 + rtsp://
        repeat(4) {
          val sock = (ss.accept() as SSLSocket)
          sock.use { s ->
            s.soTimeout = 5000
            s.startHandshake()
            val reader = s.inputStream.bufferedReader()
            val reqLine = reader.readLine().orEmpty()
            while (true) {
              val h = reader.readLine() ?: break
              if (h.isEmpty()) break
            }
            val xml =
              when {
                reqLine.startsWith("GET /serverinfo") ->
                  "<root status_code=\"200\"><PairStatus>1</PairStatus><currentgame>1</currentgame></root>"
                reqLine.startsWith("GET /resume") ->
                  "<root status_code=\"200\"><sessionUrl0>rtspenc://127.0.0.1:48010</sessionUrl0></root>"
                reqLine.startsWith("GET /cancel") -> {
                  cancelCalled = true
                  "<root status_code=\"200\"><cancel>1</cancel></root>"
                }
                reqLine.startsWith("GET /launch") -> {
                  observedLaunchCorever = Regex("corever=(\\d+)").find(reqLine)?.groupValues?.getOrNull(1)
                  "<root status_code=\"200\"><sessionUrl0>rtsp://127.0.0.1:48010</sessionUrl0></root>"
                }
                else -> "<root status_code=\"404\"/>"
              }
            val resp =
              "HTTP/1.1 200 OK\r\nContent-Type: application/xml\r\nContent-Length: ${xml.length}\r\nConnection: close\r\n\r\n$xml"
            s.outputStream.write(resp.toByteArray(Charsets.UTF_8))
            s.outputStream.flush()
          }
        }
      } catch (_: Throwable) {
      } finally {
        runCatching { ss.close() }
      }
    }

    val res = ApolloArtemisClient.launchOrResumeApolloApp(
      identity = clientIdentity,
      host = "127.0.0.1",
      httpsPort = ss.localPort,
      appId = 1,
      currentRunningAppId = 1,
    )
    serverThread.join(4000)
    assertTrue("Expected cancel before relaunch", cancelCalled)
    assertEquals("0", observedLaunchCorever)
    assertTrue("Expected relaunch success, got: ${res.errorMessage}", res.success)
    assertEquals("rtsp://127.0.0.1:48010", res.rtspUrl)
  }

  @Test
  fun `apollo ss_ping packet encodes 16-byte ascii token and 4-byte big-endian sequence`() {
    val pkt = ApolloStreamSession.buildSsPingPacket("A1B2C3D4E5F6G7H8", 0x01020304)
    assertEquals(20, pkt.size)
    assertEquals("A1B2C3D4E5F6G7H8", String(pkt, 0, 16, Charsets.US_ASCII))
    assertEquals(0x01.toByte(), pkt[16])
    assertEquals(0x02.toByte(), pkt[17])
    assertEquals(0x03.toByte(), pkt[18])
    assertEquals(0x04.toByte(), pkt[19])
  }

  @Test
  fun `apollo announce sdp includes m=video tail and required moonlight sunshine parameters`() {
    val sdp = ApolloStreamSession.buildAnnounceSdp(width = 1280, height = 720, fps = 60, videoPort = 47998)
    assertTrue(sdp.contains("a=x-nv-video[0].clientViewportWd:1280 \r\n"))
    assertTrue(sdp.contains("a=x-nv-video[0].clientViewportHt:720 \r\n"))
    assertTrue(sdp.contains("a=x-nv-video[0].clientRefreshRateX100:6000 \r\n"))
    assertTrue(sdp.contains("a=x-ml-video.configuredBitrateKbps:8000 \r\n"))
    assertTrue(sdp.contains("a=x-nv-video[0].encoderCscMode:2 \r\n"))
    assertTrue(sdp.contains("a=x-nv-audio.surround.AudioQuality:0 \r\n"))
    assertTrue(sdp.contains("a=x-nv-aqos.packetDuration:5 \r\n"))
    assertTrue(sdp.contains("t=0 0\r\nm=video 47998  \r\n"))
  }

  @Test
  fun `apollo rtsp handshake succeeds when server closes tcp socket after each response`() {
    val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val methodsSeen = mutableListOf<String>()
    val cseqsSeen = mutableListOf<String>()
    val sessionsSeen = mutableListOf<String?>()
    var announceBody = ""

    val serverThread = thread(isDaemon = true) {
      try {
        // Sunshine/Apollo handles one RTSP request per TCP socket and closes immediately after replying.
        repeat(7) {
          val s = ss.accept()
          s.use { sock ->
            sock.soTimeout = 5000
            val reader = sock.inputStream.bufferedReader(Charsets.US_ASCII)
            val reqLine = reader.readLine().orEmpty()
            val method = reqLine.substringBefore(' ')
            val target = reqLine.substringAfter(' ').substringBefore(' ')
            val headers = mutableMapOf<String, String>()
            while (true) {
              val line = reader.readLine() ?: break
              if (line.isEmpty()) break
              val idx = line.indexOf(':')
              if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
              }
            }
            val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
            val body =
              if (contentLen > 0) {
                val chars = CharArray(contentLen)
                var read = 0
                while (read < contentLen) {
                  val n = reader.read(chars, read, contentLen - read)
                  if (n <= 0) break
                  read += n
                }
                String(chars, 0, read)
              } else {
                ""
              }

            methodsSeen.add(method)
            cseqsSeen.add(headers["cseq"].orEmpty())
            sessionsSeen.add(headers["session"])
            if (method == "ANNOUNCE") announceBody = body

            val cseq = headers["cseq"] ?: "1"
            val respStr =
              when (method) {
                "OPTIONS" ->
                  "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nPublic: OPTIONS, DESCRIBE, SETUP, ANNOUNCE, PLAY\r\n\r\n"
                "DESCRIBE" -> {
                  val descSdp = "v=0\r\na=x-ss-general.featureFlags:1\r\n"
                  "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nContent-Type: application/sdp\r\nContent-Length: ${descSdp.length}\r\n\r\n$descSdp"
                }
                "SETUP" ->
                  when {
                    target.contains("audio") ->
                      "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: DEADBEEF;timeout=90\r\nTransport: unicast;server_port=48000\r\n\r\n"
                    target.contains("video") ->
                      "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: DEADBEEF\r\nTransport: unicast;server_port=47998\r\nX-SS-Ping-Payload: VIDPING123456789\r\n\r\n"
                    else ->
                      "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: DEADBEEF\r\nTransport: unicast;server_port=47999\r\nX-SS-Ping-Payload: CTRLPING12345678\r\n\r\n"
                  }
                else ->
                  "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: DEADBEEF\r\n\r\n"
              }
            sock.outputStream.write(respStr.toByteArray(Charsets.US_ASCII))
            sock.outputStream.flush()
          }
        }
      } catch (_: Throwable) {
      } finally {
        runCatching { ss.close() }
      }
    }

    val identity = ApolloCertIdentity.createNew("AABBCCDDEEFF0011")
    val session =
      ApolloStreamSession(
        identity = identity,
        host = "127.0.0.1",
        httpsPort = 47984,
        appId = 1,
        width = 1280,
        height = 720,
        fps = 60,
      )
    val info = session.performRtspHandshake("rtsp://127.0.0.1:${ss.localPort}")
    serverThread.join(4000)

    assertNotNull("Expected RTSP handshake to succeed across closed-per-response sockets: ${session.state.value.errorMessage}", info)
    assertEquals(listOf("OPTIONS", "DESCRIBE", "SETUP", "SETUP", "SETUP", "ANNOUNCE", "PLAY"), methodsSeen)
    assertEquals(listOf("1", "2", "3", "4", "5", "6", "7"), cseqsSeen)
    assertEquals("DEADBEEF", info?.sessionId)
    assertEquals(47998, info?.videoPort)
    assertEquals(47999, info?.controlPort)
    assertEquals("VIDPING123456789", info?.videoPingPayload)
    assertEquals("CTRLPING12345678", info?.controlPingPayload)
    assertTrue(announceBody.contains("m=video 47998  \r\n"))
    assertEquals("DEADBEEF", sessionsSeen[4])
    assertEquals("DEADBEEF", sessionsSeen[5])
    assertEquals("DEADBEEF", sessionsSeen[6])
  }

  @Test
  fun `webrtc preferCodecInSdp moves H264 and associated RTX payload types first`() {
    val rawSdp = listOf(
      "v=0",
      "o=- 1 1 IN IP4 127.0.0.1",
      "s=-",
      "t=0 0",
      "m=video 9 UDP/TLS/RTP/SAVPF 96 97 98 99 102 103",
      "a=rtpmap:96 VP8/90000",
      "a=rtpmap:97 rtx/90000",
      "a=fmtp:97 apt=96",
      "a=rtpmap:98 VP9/90000",
      "a=rtpmap:99 rtx/90000",
      "a=fmtp:99 apt=98",
      "a=rtpmap:102 H264/90000",
      "a=rtpmap:103 rtx/90000",
      "a=fmtp:103 apt=102",
    ).joinToString("\r\n")

    val reordered = WebRtcSession.preferCodecInSdp(rawSdp, mediaType = "video", codecName = "H264")
    val mVideoLine = reordered.lineSequence().first { it.startsWith("m=video ") }
    assertEquals("m=video 9 UDP/TLS/RTP/SAVPF 102 103 96 97 98 99", mVideoLine)

    // AUTO leaves SDP untouched
    assertEquals(rawSdp, WebRtcSession.preferCodecInSdp(rawSdp, mediaType = "video", codecName = "AUTO"))
  }

  @Test
  fun `webrtc formatAuthHeader handles Bearer, Basic user-pass, raw token, and blank`() {
    assertEquals(null, WebRtcSession.formatAuthHeader("   "))
    assertEquals("Bearer my-token", WebRtcSession.formatAuthHeader("my-token"))
    assertEquals("Bearer already-prefixed", WebRtcSession.formatAuthHeader("Bearer already-prefixed"))
    val basic = WebRtcSession.formatAuthHeader("alice:secret")
    assertNotNull(basic)
    assertTrue(basic!!.startsWith("Basic "))
  }

  @Test
  fun `webrtc parseSignalingPayload recognizes raw SDP offer and fallback answer`() {
    val rawSdp = "v=0\r\no=- 0 0 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n"
    val asOffer = WebRtcSession.parseSignalingPayload(rawSdp, fallbackAnswerIfLocalOffer = false)
    assertTrue(asOffer is ParsedSignalingMessage.Sdp)
    assertEquals("offer", (asOffer as ParsedSignalingMessage.Sdp).type)

    val asAnswer = WebRtcSession.parseSignalingPayload(rawSdp, fallbackAnswerIfLocalOffer = true)
    assertTrue(asAnswer is ParsedSignalingMessage.Sdp)
    assertEquals("answer", (asAnswer as ParsedSignalingMessage.Sdp).type)
  }

  @Test
  fun `webrtc buildIceServers merges custom stun defaults and turn credentials`() {
    val servers =
      WebRtcSession.buildIceServers(
        stunUrl = "stun:stun.tailscale.local:3478",
        turnUrl = "turn:turn.example.com:3478?transport=udp",
        turnUser = "prism",
        turnPass = "s3cr3t",
      )
    assertTrue(servers.any { it.urls.any { u -> u.contains("stun.tailscale.local") } })
    assertTrue(servers.any { it.urls.any { u -> u.contains("stun.l.google.com") } })
    val turnServer = servers.firstOrNull { it.urls.any { u -> u.contains("turn.example.com") } }
    assertNotNull(turnServer)
    assertEquals("prism", turnServer?.username)
    assertEquals("s3cr3t", turnServer?.password)
  }

  @Test
  fun `oracle voice directive parser extracts spatial commands and falls back to AskOracle`() {
    val compound =
      OracleAiRepository.parseVoiceDirectives(
        "Oracle, engage stealth mode, recenter horizon, and open detective scan"
      )
    assertTrue(compound.any { it == ParsedVoiceCommand.ToggleStealth(enable = true) })
    assertTrue(compound.any { it == ParsedVoiceCommand.RecenterHorizon })
    assertTrue(compound.any { it == ParsedVoiceCommand.OpenDetectiveScan })

    val disableStealth = OracleAiRepository.parseVoiceDirectives("Disable stealth and switch to X-axis")
    assertTrue(disableStealth.any { it == ParsedVoiceCommand.ToggleStealth(enable = false) })
    assertTrue(disableStealth.any { it == ParsedVoiceCommand.SetOpticalPreset("X") })

    val openEnded = OracleAiRepository.parseVoiceDirectives("What is the latency of WebRTC over Tailscale?")
    assertEquals(
      listOf(ParsedVoiceCommand.AskOracle("What is the latency of WebRTC over Tailscale?")),
      openEnded,
    )
  }

  @Test
  fun `oracle window kinds and stealth mode default safely in WorkspaceSettings`() {
    val defaults = WorkspaceSettings()
    assertFalse(defaults.stealthModeEnabled)
    val briefingWin = SpatialWindow(id = "ob", title = "Briefing", kind = WindowKind.ORACLE_BRIEFING)
    val scanWin = SpatialWindow(id = "os", title = "Scan", kind = WindowKind.ORACLE_SCAN)
    assertEquals(WindowKind.ORACLE_BRIEFING, briefingWin.kind)
    assertEquals(WindowKind.ORACLE_SCAN, scanWin.kind)
  }
}
