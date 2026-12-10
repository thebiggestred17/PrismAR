package com.example.apollo

import android.annotation.SuppressLint
import android.media.MediaCodec
import android.media.MediaFormat
import android.view.KeyEvent
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

enum class ApolloStreamPhase(val label: String) {
  IDLE("Idle"),
  LAUNCHING("Launching Apollo…"),
  RTSP_HANDSHAKE("RTSP Handshake…"),
  STREAMING("Live Stream"),
  ERROR("Stream Error"),
}

data class ApolloStreamUiState(
  val phase: ApolloStreamPhase = ApolloStreamPhase.IDLE,
  val width: Int = 1280,
  val height: Int = 720,
  val fps: Int = 60,
  val enetConnected: Boolean = false,
  val packetsReceived: Long = 0L,
  val framesDecoded: Long = 0L,
  val rtspUrl: String = "",
  val errorMessage: String? = null,
)

/**
 * Native GameStream RTSP + UDP H.264 MediaCodec + ENet Control + Encrypted Mouse/Keyboard
 * session connecting PrismAR directly to Apollo / Sunshine.
 */
class ApolloStreamSession(
  private val identity: ApolloCertIdentity,
  private val host: String,
  private val httpsPort: Int,
  private val appId: Int,
  private val width: Int = 1280,
  private val height: Int = 720,
  private val fps: Int = 60,
  private val currentRunningAppId: Int = 0,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _state =
    MutableStateFlow(ApolloStreamUiState(phase = ApolloStreamPhase.IDLE, width = width, height = height, fps = fps))
  val state: StateFlow<ApolloStreamUiState> = _state.asStateFlow()

  @Volatile
  private var videoSurface: Surface? = null

  @Volatile
  private var mediaCodec: MediaCodec? = null
  private val codecLock = Any()

  @Volatile
  private var stopped = false

  @Volatile
  private var riKey: ByteArray = ByteArray(16)

  @Volatile
  private var riKeyId: Int = 0
  private val inputSeq = AtomicInteger(0)
  private val controlSendQueue = LinkedBlockingQueue<Pair<Int, ByteArray>>()
  private val frameQueue = LinkedBlockingQueue<ByteArray>(30)

  private var mainJob: Job? = null
  private var videoSocket: DatagramSocket? = null
  private var controlSocket: DatagramSocket? = null

  fun attachSurface(surface: Surface?) {
    synchronized(codecLock) {
      videoSurface = surface
      if (surface == null) {
        releaseCodecLocked()
      } else if (_state.value.phase == ApolloStreamPhase.STREAMING && mediaCodec == null) {
        initCodecLocked(surface, _state.value.width, _state.value.height)
      }
    }
  }

  fun start() {
    if (mainJob?.isActive == true) return
    stopped = false
    mainJob =
      scope.launch {
        _state.value = ApolloStreamUiState(phase = ApolloStreamPhase.LAUNCHING, width = width, height = height, fps = fps)
        val launchRes =
          ApolloArtemisClient.launchOrResumeApolloApp(
            identity = identity,
            host = host,
            httpsPort = httpsPort,
            appId = appId,
            width = width,
            height = height,
            fps = fps,
            currentRunningAppId = currentRunningAppId,
          )
        if (!launchRes.success) {
          _state.value =
            _state.value.copy(
              phase = ApolloStreamPhase.ERROR,
              errorMessage = launchRes.errorMessage ?: "Failed to launch Apollo stream",
            )
          return@launch
        }

        riKey = launchRes.riKey
        riKeyId = launchRes.riKeyId
        _state.value =
          _state.value.copy(
            phase = ApolloStreamPhase.RTSP_HANDSHAKE,
            rtspUrl = launchRes.rtspUrl,
            errorMessage = null,
          )

        val rtspInfo = performRtspHandshake(launchRes.rtspUrl)
        if (rtspInfo == null) {
          runCatching { ApolloArtemisClient.cancelApolloSession(identity, host, httpsPort) }
          if (_state.value.phase != ApolloStreamPhase.ERROR) {
            _state.value =
              _state.value.copy(
                phase = ApolloStreamPhase.ERROR,
                errorMessage = "RTSP handshake failed with $host",
              )
          }
          return@launch
        }

        _state.value = _state.value.copy(phase = ApolloStreamPhase.STREAMING, errorMessage = null)
        synchronized(codecLock) {
          videoSurface?.let { initCodecLocked(it, width, height) }
        }

        val targetAddr = InetAddress.getByName(host)
        val controlJob = launch {
          runEnetControlLoop(
            targetAddr = targetAddr,
            controlPort = rtspInfo.controlPort,
            controlPingPayload = rtspInfo.controlPingPayload,
          )
        }
        val decodeJob = launch { runDecoderLoop() }
        val videoJob = launch {
          runVideoUdpLoop(
            targetAddr = targetAddr,
            videoPort = rtspInfo.videoPort,
            videoPingPayload = rtspInfo.videoPingPayload,
          )
        }

        controlJob.join()
        decodeJob.join()
        videoJob.join()
      }
  }

  fun requestIdrFrame() {
    // Moonlight/Sunshine INVALIDATE_REF_FRAMES (0x0302) expects 24-byte payload (3x int64 = 0)
    controlSendQueue.offer(0x0302 to ByteArray(24))
  }

  fun sendMouseAbsolute(x: Int, y: Int, refW: Int = width, refH: Int = height) {
    val buf = ByteBuffer.allocate(18).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(0x00000005) // PACKET_TYPE_MOUSE_MOVE_ABS
    buf.order(ByteOrder.BIG_ENDIAN)
    buf.putShort(x.coerceIn(0, refW.coerceAtLeast(1)).toShort())
    buf.putShort(y.coerceIn(0, refH.coerceAtLeast(1)).toShort())
    buf.putShort(0) // unused
    buf.putShort(refW.coerceAtLeast(1).toShort())
    buf.putShort(refH.coerceAtLeast(1).toShort())
    enqueueEncryptedInput(buf.array().copyOf(14))
  }

  fun sendMouseRelative(dx: Int, dy: Int) {
    val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(0x00000007) // PACKET_TYPE_MOUSE_MOVE_REL
    buf.order(ByteOrder.BIG_ENDIAN)
    buf.putShort(dx.coerceIn(-32767, 32767).toShort())
    buf.putShort(dy.coerceIn(-32767, 32767).toShort())
    enqueueEncryptedInput(buf.array())
  }

  fun sendMouseButton(button: Int, down: Boolean) {
    // button: 1=Left, 2=Middle, 3=Right
    val buf = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(0x00000008) // PACKET_TYPE_MOUSE_BUTTON
    buf.put(if (down) 0x07 else 0x08) // BUTTON_ACTION_PRESS / RELEASE
    buf.order(ByteOrder.BIG_ENDIAN)
    buf.putInt(button)
    enqueueEncryptedInput(buf.array())
  }

  fun sendMouseScroll(notchesY: Int) {
    val amt = (notchesY * 120).coerceIn(-32767, 32767).toShort()
    val buf = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(0x0000000A) // PACKET_TYPE_SCROLL
    buf.order(ByteOrder.BIG_ENDIAN)
    buf.putShort(amt)
    buf.putShort(amt)
    buf.putShort(0)
    enqueueEncryptedInput(buf.array())
  }

  fun sendKey(windowsVk: Int, down: Boolean, modifiersMask: Int = 0) {
    if (windowsVk <= 0) return
    val buf = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(0x00000003) // PACKET_TYPE_KEYBOARD
    buf.put(0) // flags
    buf.put(if (down) 0x03 else 0x04) // KEY_ACTION_DOWN / UP
    buf.putShort(((windowsVk and 0xFF) or 0x8000).toShort())
    buf.put((modifiersMask and 0xFF).toByte())
    buf.put(0)
    enqueueEncryptedInput(buf.array())
  }

  fun tapKey(windowsVk: Int, modifiersMask: Int = 0) {
    sendKey(windowsVk, down = true, modifiersMask = modifiersMask)
    sendKey(windowsVk, down = false, modifiersMask = modifiersMask)
  }

  @SuppressLint("GetInstance")
  private fun enqueueEncryptedInput(rawInput: ByteArray) {
    if (_state.value.phase != ApolloStreamPhase.STREAMING) return
    val seq = inputSeq.incrementAndGet()
    val iv = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
      putInt(riKeyId + seq)
    }.array()
    val encrypted =
      runCatching {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(riKey, "AES"), IvParameterSpec(iv))
        cipher.doFinal(rawInput)
      }.getOrNull() ?: return

    // NV_INPUT_HEADER: u16 packetType(0x0206 LE) + u16 length(LE) + u32 encSize(BE) + encrypted
    val payload = ByteBuffer.allocate(4 + encrypted.size).order(ByteOrder.BIG_ENDIAN)
    payload.putInt(encrypted.size)
    payload.put(encrypted)
    controlSendQueue.offer(0x0206 to payload.array())
  }

  fun stop(cancelRemoteSession: Boolean = false) {
    stopped = true
    mainJob?.cancel()
    runCatching { videoSocket?.close() }
    runCatching { controlSocket?.close() }
    synchronized(codecLock) { releaseCodecLocked() }
    if (cancelRemoteSession) {
      CoroutineScope(Dispatchers.IO).launch {
        ApolloArtemisClient.cancelApolloSession(identity, host, httpsPort)
      }
    }
    scope.cancel()
  }

  internal data class RtspDescribeInfo(
    val videoPingPayload: String = "",
    val controlPingPayload: String = "",
    val audioPingPayload: String = "",
    val videoPortOverride: Int? = null,
    val controlPortOverride: Int? = null,
  )

  internal data class RtspSessionInfo(
    val videoPort: Int,
    val controlPort: Int,
    val sessionId: String,
    val videoPingPayload: String,
    val controlPingPayload: String,
  )

  private data class RtspResponse(
    val code: Int,
    val statusLine: String,
    val headers: Map<String, String>,
    val body: String,
    val eof: Boolean = false,
  )

  internal fun performRtspHandshake(rtspUrl: String): RtspSessionInfo? {
    return runCatching {
      val uri = URI(rtspUrl)
      if (uri.scheme.equals("rtspenc", ignoreCase = true)) {
        _state.value =
          _state.value.copy(
            phase = ApolloStreamPhase.ERROR,
            errorMessage = "Apollo returned rtspenc:// ($rtspUrl); cancel active session and reconnect for rtsp://",
          )
        return null
      }
      val rHost = uri.host?.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: host
      val rPort = if (uri.port > 0) uri.port else 48010

      var cseq = 1
      var sessionId = ""
      var videoPort = 47998
      var controlPort = 47999

      // Sunshine/Apollo closes the TCP RTSP socket after each response (matching NVIDIA GFE and
      // moonlight-common-c's transactRtspMessageTcp), so each RTSP step opens a fresh TCP connection
      // while preserving CSeq and the Session ID across the handshake.
      fun rtspReq(
        method: String,
        target: String,
        extraHeaders: Map<String, String> = emptyMap(),
        body: String? = null,
      ): RtspResponse {
        val sb = StringBuilder()
        sb.append("$method $target RTSP/1.0\r\n")
        sb.append("CSeq: ${cseq++}\r\n")
        sb.append("X-GS-ClientVersion: 14\r\n")
        sb.append("Host: $rHost:$rPort\r\n")
        if (sessionId.isNotEmpty()) sb.append("Session: $sessionId\r\n")
        extraHeaders.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        val bodyBytes = body?.toByteArray(Charsets.US_ASCII)
        if (bodyBytes != null) {
          sb.append("Content-Length: ${bodyBytes.size}\r\n")
        }
        sb.append("\r\n")

        val socket = Socket()
        socket.tcpNoDelay = true
        socket.soTimeout = 15_000
        socket.connect(InetSocketAddress(rHost, rPort), 8_000)

        return socket.use { s ->
          val input = BufferedInputStream(s.getInputStream())
          val output = s.getOutputStream()
          output.write(sb.toString().toByteArray(Charsets.US_ASCII))
          if (bodyBytes != null) output.write(bodyBytes)
          output.flush()

          val respHeaders = mutableMapOf<String, String>()
          val statusLine =
            readLineCrLf(input)
              ?: return@use RtspResponse(
                code = -1,
                statusLine = "EOF (server closed socket)",
                headers = emptyMap(),
                body = "",
                eof = true,
              )
          val code = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: 500
          while (true) {
            val line = readLineCrLf(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
              respHeaders[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
          }
          val contentLen = respHeaders["content-length"]?.toIntOrNull() ?: 0
          val respBody =
            when {
              contentLen > 0 -> String(readExactBytes(input, contentLen), Charsets.US_ASCII)
              respHeaders["content-type"]?.contains("sdp", ignoreCase = true) == true -> {
                String(input.readBytes(), Charsets.US_ASCII)
              }
              else -> ""
            }
          respHeaders["session"]?.substringBefore(';')?.trim()?.let { if (it.isNotEmpty()) sessionId = it }
          RtspResponse(code, statusLine, respHeaders, respBody, eof = false)
        }
      }

      fun failRtsp(stage: String, resp: RtspResponse): Nothing? {
        val detail =
          buildString {
            append("RTSP ").append(stage).append(": ").append(resp.statusLine)
            val bodySnippet = resp.body.trim().take(120)
            if (bodySnippet.isNotEmpty()) append(" — ").append(bodySnippet)
          }
        _state.value = _state.value.copy(phase = ApolloStreamPhase.ERROR, errorMessage = detail)
        return null
      }

      val baseTarget = "rtsp://$rHost:$rPort"
      val optResp = rtspReq("OPTIONS", baseTarget)
      if (optResp.code !in 200..299) return failRtsp("OPTIONS", optResp)

      val descResp =
        rtspReq(
          "DESCRIBE",
          baseTarget,
          mapOf("Accept" to "application/sdp", "If-Modified-Since" to "Thu, 01 Jan 1970 00:00:00 GMT"),
        )
      if (descResp.code !in 200..299) return failRtsp("DESCRIBE", descResp)
      val descInfo = parseDescribeSdp(descResp.body)
      descInfo.videoPortOverride?.let { videoPort = it }
      descInfo.controlPortOverride?.let { controlPort = it }

      var audResp =
        rtspReq("SETUP", "streamid=audio/0/0", mapOf("Transport" to "unicast;X-GS-ClientPort=50000-50001"))
      if (audResp.code !in 200..299 && !audResp.eof) {
        audResp = rtspReq("SETUP", "$baseTarget/streamid=audio/0/0", mapOf("Transport" to "unicast;X-GS-ClientPort=50000-50001"))
      }
      if (audResp.code !in 200..299) return failRtsp("SETUP audio", audResp)

      var vidResp =
        rtspReq("SETUP", "streamid=video/0/0", mapOf("Transport" to "unicast;X-GS-ClientPort=50002-50003"))
      if (vidResp.code !in 200..299 && !vidResp.eof) {
        vidResp = rtspReq("SETUP", "$baseTarget/streamid=video/0/0", mapOf("Transport" to "unicast;X-GS-ClientPort=50002-50003"))
      }
      if (vidResp.code !in 200..299) return failRtsp("SETUP video", vidResp)
      parseServerPortFromTransport(vidResp.headers["transport"])?.let { videoPort = it }
      val resolvedVideoPing =
        vidResp.headers["x-ss-ping-payload"]?.takeIf { it.isNotBlank() } ?: descInfo.videoPingPayload

      var ctrlStreamTarget = "streamid=control/13/0"
      var ctrlResp =
        rtspReq("SETUP", ctrlStreamTarget, mapOf("Transport" to "unicast;X-GS-ClientPort=50004-50005"))
      if (ctrlResp.code !in 200..299 && !ctrlResp.eof) {
        ctrlStreamTarget = "streamid=control/0/0"
        ctrlResp = rtspReq("SETUP", ctrlStreamTarget, mapOf("Transport" to "unicast;X-GS-ClientPort=50004-50005"))
      }
      if (ctrlResp.code !in 200..299 && !ctrlResp.eof) {
        ctrlStreamTarget = "$baseTarget/streamid=control/13/0"
        ctrlResp = rtspReq("SETUP", ctrlStreamTarget, mapOf("Transport" to "unicast;X-GS-ClientPort=50004-50005"))
      }
      if (ctrlResp.code !in 200..299) return failRtsp("SETUP control", ctrlResp)
      parseServerPortFromTransport(ctrlResp.headers["transport"])?.let { controlPort = it }
      val resolvedControlPing =
        ctrlResp.headers["x-ss-ping-payload"]?.takeIf { it.isNotBlank() } ?: descInfo.controlPingPayload

      val sdp = buildAnnounceSdp(width = width, height = height, fps = fps, videoPort = videoPort)
      var annResp = rtspReq("ANNOUNCE", ctrlStreamTarget, mapOf("Content-Type" to "application/sdp"), sdp)
      if (annResp.code !in 200..299 && !annResp.eof) {
        annResp = rtspReq("ANNOUNCE", baseTarget, mapOf("Content-Type" to "application/sdp"), sdp)
      }
      if (annResp.code !in 200..299) return failRtsp("ANNOUNCE", annResp)

      var playResp = rtspReq("PLAY", "/")
      if (playResp.code !in 200..299 && !playResp.eof) {
        playResp = rtspReq("PLAY", "$baseTarget/")
      }
      if (playResp.code !in 200..299 && !playResp.eof) {
        playResp = rtspReq("PLAY", "streamid=video/0/0")
      }
      if (playResp.code !in 200..299) return failRtsp("PLAY", playResp)

      RtspSessionInfo(
        videoPort = videoPort,
        controlPort = controlPort,
        sessionId = sessionId,
        videoPingPayload = resolvedVideoPing,
        controlPingPayload = resolvedControlPing,
      )
    }.getOrElse { err ->
      _state.value =
        _state.value.copy(
          phase = ApolloStreamPhase.ERROR,
          errorMessage = "RTSP connect failed ($rtspUrl): ${err.message ?: "unreachable"}",
        )
      null
    }
  }

  private fun runVideoUdpLoop(
    targetAddr: InetAddress,
    videoPort: Int,
    videoPingPayload: String,
  ) {
    val sock = DatagramSocket()
    videoSocket = sock
    sock.soTimeout = 400
    runCatching { sock.receiveBufferSize = 2 * 1024 * 1024 }

    val legacyPing = "PING".toByteArray(Charsets.US_ASCII)
    val videoPingSeq = AtomicInteger(0)

    val pingJob =
      scope.launch {
        while (isActive && !stopped && !sock.isClosed) {
          if (videoPingPayload.isNotBlank()) {
            val ssPing = buildSsPingPacket(videoPingPayload, videoPingSeq.getAndIncrement())
            runCatching { sock.send(DatagramPacket(ssPing, ssPing.size, targetAddr, videoPort)) }
          } else {
            runCatching { sock.send(DatagramPacket(legacyPing, legacyPing.size, targetAddr, videoPort)) }
          }
          delay(400L)
        }
      }

    val rxBuf = ByteArray(2048)
    val rxPkt = DatagramPacket(rxBuf, rxBuf.size)
    var currentFrameIdx = -1
    var lastPacketSeq = -1
    var frameCorrupt = false
    var hasSeenKeyframe = false
    var lastIdrReqMs = System.currentTimeMillis()
    var totalVideoPackets = 0L
    val frameAsm = ByteArrayOutputStream(65536)

    try {
      while (!stopped && !sock.isClosed) {
        val got = runCatching { sock.receive(rxPkt); true }.getOrDefault(false)
        if (!got) {
          if (!hasSeenKeyframe && System.currentTimeMillis() - lastIdrReqMs > 1200L) {
            lastIdrReqMs = System.currentTimeMillis()
            requestIdrFrame()
          }
          continue
        }

        val len = rxPkt.length
        if (len < 28) continue // 12 RTP + 16 NV_VIDEO_PACKET
        val b0 = rxBuf[0].toInt() and 0xFF
        if ((b0 ushr 6) != 2) continue // require RTP v2

        var off = 12 + (b0 and 0x0F) * 4
        if ((b0 and 0x10) != 0) {
          if (off + 4 > len) continue
          val extWords = ((rxBuf[off + 2].toInt() and 0xFF) shl 8) or (rxBuf[off + 3].toInt() and 0xFF)
          off += 4 + extWords * 4
        }
        if (off + 16 > len) continue

        val pktSeq = (readLe32(rxBuf, off) ushr 8) and 0xFFFFFF
        val frameIdx = readLe32(rxBuf, off + 4)
        val flags = rxBuf[off + 8].toInt() and 0xFF
        val fecInfo = readLe32(rxBuf, off + 12)
        val shardIdx = (fecInfo ushr 12) and 0x3FF
        val nrDataShards = (fecInfo ushr 22) and 0x3FF

        val isPicData = (flags and 0x01) != 0
        val isEof = (flags and 0x02) != 0
        val isSof = (flags and 0x04) != 0
        if (!isPicData || (nrDataShards > 0 && shardIdx >= nrDataShards)) continue

        totalVideoPackets += 1L
        if (totalVideoPackets == 1L || totalVideoPackets % 25L == 0L) {
          _state.value = _state.value.copy(packetsReceived = totalVideoPackets)
        }

        if (frameIdx != currentFrameIdx) {
          frameAsm.reset()
          currentFrameIdx = frameIdx
          frameCorrupt = !isSof
        } else if (lastPacketSeq >= 0 && ((pktSeq - lastPacketSeq) and 0xFFFFFF) > 1) {
          frameCorrupt = true
        }
        lastPacketSeq = pktSeq

        var dataStart = off + 16
        if (isSof) {
          val afterNvVideoHeader = (dataStart + 8).coerceAtMost(len)
          val nalOffset =
            findAnnexBStartCode(rxBuf, afterNvVideoHeader, len).let {
              if (it >= afterNvVideoHeader) it else findAnnexBStartCode(rxBuf, dataStart, len)
            }
          if (nalOffset >= dataStart) {
            dataStart = nalOffset
            frameCorrupt = false
          }
        }
        if (!frameCorrupt && dataStart < len) {
          frameAsm.write(rxBuf, dataStart, len - dataStart)
        }
        if (isEof && !frameCorrupt && frameAsm.size() > 0) {
          val assembled = frameAsm.toByteArray()
          frameAsm.reset()
          val isIdr = containsH264IdrOrConfig(assembled)
          if (isIdr) hasSeenKeyframe = true
          if (hasSeenKeyframe) {
            offerFrame(EncodedFrame(assembled, isKeyFrame = isIdr))
          } else if (System.currentTimeMillis() - lastIdrReqMs > 1000L) {
            lastIdrReqMs = System.currentTimeMillis()
            requestIdrFrame()
          }
        }
      }
    } finally {
      pingJob.cancel()
      runCatching { sock.close() }
    }
  }

  private data class EncodedFrame(val bytes: ByteArray, val isKeyFrame: Boolean)
  private val encodedFrameQueue = LinkedBlockingQueue<EncodedFrame>(45)

  private fun offerFrame(frame: EncodedFrame) {
    if (!encodedFrameQueue.offer(frame)) {
      encodedFrameQueue.poll()
      encodedFrameQueue.offer(frame)
    }
  }

  private fun runDecoderLoop() {
    val info = MediaCodec.BufferInfo()
    while (!stopped) {
      val frame = encodedFrameQueue.poll(80, java.util.concurrent.TimeUnit.MILLISECONDS)
      val codec = mediaCodec ?: continue
      if (frame != null) {
        runCatching {
          val inIdx = codec.dequeueInputBuffer(15_000)
          if (inIdx >= 0) {
            val buf = codec.getInputBuffer(inIdx)
            buf?.clear()
            val len = frame.bytes.size.coerceAtMost(buf?.capacity() ?: frame.bytes.size)
            buf?.put(frame.bytes, 0, len)
            val codecFlags = if (frame.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            codec.queueInputBuffer(inIdx, 0, len, System.nanoTime() / 1000L, codecFlags)
          }
        }
      }
      runCatching {
        while (true) {
          val outIdx = codec.dequeueOutputBuffer(info, 0)
          if (outIdx >= 0) {
            codec.releaseOutputBuffer(outIdx, true)
            _state.value = _state.value.copy(framesDecoded = _state.value.framesDecoded + 1)
          } else {
            break
          }
        }
      }
    }
  }

  private fun runEnetControlLoop(
    targetAddr: InetAddress,
    controlPort: Int,
    controlPingPayload: String,
  ) {
    val sock = DatagramSocket()
    controlSocket = sock
    sock.soTimeout = 40
    val connectId = SecureRandom().nextInt()
    var peerId = ENET_MAX_PEER_ID
    var outgoingSessionId = 0
    var outgoingSeq = 1
    var lastPeerSentTime = 0
    var connected = false

    var controlPingSeq = 0
    fun sendControlPing() {
      val pkt =
        if (controlPingPayload.isNotBlank()) {
          buildSsPingPacket(controlPingPayload, controlPingSeq++)
        } else {
          "PING".toByteArray(Charsets.US_ASCII)
        }
      runCatching { sock.send(DatagramPacket(pkt, pkt.size, targetAddr, controlPort)) }
    }
    sendControlPing()
    runCatching { Thread.sleep(25L) }

    fun buildHeaderWord(remotePeer: Int, session: Int): Int =
      0x8000 or ((session and 0x03) shl 12) or (remotePeer and 0x0FFF)

    fun sendRawEnet(cmdBytes: ByteArray, remotePeer: Int, session: Int, sent: Int) {
      val pkt = ByteBuffer.allocate(4 + cmdBytes.size).order(ByteOrder.BIG_ENDIAN)
      pkt.putShort(buildHeaderWord(remotePeer, session).toShort())
      pkt.putShort((sent and 0xFFFF).toShort())
      pkt.put(cmdBytes)
      val arr = pkt.array()
      runCatching { sock.send(DatagramPacket(arr, arr.size, targetAddr, controlPort)) }
    }

    val connectCmd =
      ByteBuffer.allocate(48).order(ByteOrder.BIG_ENDIAN).apply {
        put(0x82.toByte()) // cmd 2 (CONNECT) | ACKNOWLEDGE flag
        put(0xFF.toByte()) // channelID
        putShort(outgoingSeq++.toShort())
        putShort(0) // outgoingPeerID = 0 (client peer slot)
        put(0) // incomingSessionID
        put(0) // outgoingSessionID
        putInt(1400) // mtu
        putInt(32768) // windowSize
        putInt(2) // channelCount
        putInt(0) // incomingBandwidth
        putInt(0) // outgoingBandwidth
        putInt(5000) // packetThrottleInterval
        putInt(2) // packetThrottleAcceleration
        putInt(2) // packetThrottleDeceleration
        putInt(connectId) // connectID
        putInt(0) // data
      }.array()

    sendRawEnet(connectCmd, ENET_MAX_PEER_ID, 0, (System.currentTimeMillis() and 0xFFFF).toInt())

    val rxBuf = ByteArray(1500)
    val rxPkt = DatagramPacket(rxBuf, rxBuf.size)
    var lastConnectAttemptMs = System.currentTimeMillis()
    var connectAttempts = 1
    var lastPingMs = System.currentTimeMillis()

    try {
      while (!stopped && !sock.isClosed) {
        val now = System.currentTimeMillis()
        if (!connected && connectAttempts < 20 && now - lastConnectAttemptMs > 500L) {
          lastConnectAttemptMs = now
          connectAttempts++
          sendControlPing()
          sendRawEnet(connectCmd, ENET_MAX_PEER_ID, 0, (now and 0xFFFF).toInt())
        }

        val got = runCatching { sock.receive(rxPkt); true }.getOrDefault(false)
        if (got && rxPkt.length >= 4) {
          val parsed = parseEnetCommands(rxBuf, rxPkt.length)
          if (parsed.sentTime != null) {
            lastPeerSentTime = parsed.sentTime
          }

          for (cmd in parsed.commands) {
            if ((cmd.flags and 0x80) != 0 && cmd.command != 1) {
              val targetPeer = if (cmd.command == 3 && cmd.verifyPeerId != null) cmd.verifyPeerId else peerId
              val targetSession =
                if (cmd.command == 3 && cmd.verifyOutgoingSession != null) cmd.verifyOutgoingSession
                else outgoingSessionId
              if (targetPeer != ENET_MAX_PEER_ID) {
                val ackCmd =
                  ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
                    put(1) // ACKNOWLEDGE
                    put(cmd.channel.toByte())
                    putShort(0)
                    putShort(cmd.seq.toShort())
                    putShort((lastPeerSentTime and 0xFFFF).toShort())
                  }.array()
                sendRawEnet(ackCmd, targetPeer, targetSession, (System.currentTimeMillis() and 0xFFFF).toInt())
              }
            }

            if (cmd.command == 3 && !connected && cmd.verifyPeerId != null) {
              peerId = cmd.verifyPeerId and 0x0FFF
              outgoingSessionId = (cmd.verifyOutgoingSession ?: 0) and 0x03
              connected = true
              _state.value = _state.value.copy(enetConnected = true)
              // Sunshine/Apollo START_B (0x0307) has 1-byte {0}, then 24-byte IDR request (0x0302)
              controlSendQueue.offer(0x0307 to byteArrayOf(0x00))
              requestIdrFrame()
            }
          }
        }

        if (connected) {
          while (true) {
            val item = controlSendQueue.poll() ?: break
            val (type, payload) = item
            val msg =
              ByteBuffer.allocate(4 + payload.size).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(type.toShort())
                putShort(payload.size.toShort())
                put(payload)
              }.array()
            val sendCmd =
              ByteBuffer.allocate(6 + msg.size).order(ByteOrder.BIG_ENDIAN).apply {
                put(0x86.toByte()) // SEND_RELIABLE | ACKNOWLEDGE
                put(0) // channel 0
                putShort(outgoingSeq++.toShort())
                putShort(msg.size.toShort())
                put(msg)
              }.array()
            sendRawEnet(sendCmd, peerId, outgoingSessionId, (System.currentTimeMillis() and 0xFFFF).toInt())
          }

          val pingNow = System.currentTimeMillis()
          if (pingNow - lastPingMs > 1500L) {
            lastPingMs = pingNow
            val pingCmd =
              ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).apply {
                put(0x85.toByte()) // PING | ACKNOWLEDGE
                put(0xFF.toByte())
                putShort(outgoingSeq++.toShort())
              }.array()
            sendRawEnet(pingCmd, peerId, outgoingSessionId, (pingNow and 0xFFFF).toInt())
          }
        }
      }
    } finally {
      runCatching { sock.close() }
    }
  }

  private fun initCodecLocked(surface: Surface, w: Int, h: Int) {
    runCatching {
      val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
      val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
      codec.configure(fmt, surface, null, 0)
      codec.start()
      mediaCodec = codec
    }.onFailure { err ->
      _state.value =
        _state.value.copy(
          phase = ApolloStreamPhase.ERROR,
          errorMessage = "H.264 decoder init error: ${err.message}",
        )
    }
  }

  private fun releaseCodecLocked() {
    val c = mediaCodec
    mediaCodec = null
    if (c != null) {
      runCatching { c.stop() }
      runCatching { c.release() }
    }
  }

  private fun findAnnexBStartCode(buf: ByteArray, from: Int, limit: Int): Int {
    for (i in from until (limit - 3)) {
      if (buf[i] == 0.toByte() && buf[i + 1] == 0.toByte()) {
        if (buf[i + 2] == 1.toByte()) return i
        if (i + 4 < limit && buf[i + 2] == 0.toByte() && buf[i + 3] == 1.toByte()) return i
      }
    }
    return -1
  }

  private fun readLe32(b: ByteArray, off: Int): Int =
    (b[off].toInt() and 0xFF) or
      ((b[off + 1].toInt() and 0xFF) shl 8) or
      ((b[off + 2].toInt() and 0xFF) shl 16) or
      ((b[off + 3].toInt() and 0xFF) shl 24)

  private fun readLineCrLf(input: BufferedInputStream): String? {
    val out = ByteArrayOutputStream()
    var prev = 0
    while (out.size() < 8192) {
      val b = input.read()
      if (b == -1) return if (out.size() == 0) null else out.toString(Charsets.US_ASCII.name())
      if (b == '\n'.code && prev == '\r'.code) {
        val raw = out.toByteArray()
        return String(raw, 0, (raw.size - 1).coerceAtLeast(0), Charsets.US_ASCII)
      }
      out.write(b)
      prev = b
    }
    return out.toString(Charsets.US_ASCII.name())
  }

  private fun readExactBytes(input: BufferedInputStream, count: Int): ByteArray {
    val out = ByteArray(count)
    var off = 0
    while (off < count) {
      val r = input.read(out, off, count - off)
      if (r <= 0) break
      off += r
    }
    return if (off == count) out else out.copyOf(off)
  }

  private fun containsH264IdrOrConfig(data: ByteArray): Boolean {
    var i = 0
    val limit = data.size - 4
    while (i < limit) {
      if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
        val nalOff =
          when {
            data[i + 2] == 1.toByte() -> i + 3
            i + 4 < data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte() -> i + 4
            else -> -1
          }
        if (nalOff in 0 until data.size) {
          val nalType = data[nalOff].toInt() and 0x1F
          if (nalType == 5 || nalType == 7 || nalType == 8) return true
          i = nalOff + 1
          continue
        }
      }
      i++
    }
    return false
  }

  internal data class ParsedEnetCommand(
    val command: Int,
    val flags: Int,
    val channel: Int,
    val seq: Int,
    val verifyPeerId: Int? = null,
    val verifyOutgoingSession: Int? = null,
  )

  internal data class ParsedEnetPacket(
    val sentTime: Int?,
    val commands: List<ParsedEnetCommand>,
  )

  companion object {
    const val ENET_MAX_PEER_ID = 0x0FFF

    internal fun buildAnnounceSdp(
      width: Int,
      height: Int,
      fps: Int,
      videoPort: Int,
      bitrateKbps: Int = 8000,
    ): String =
      buildString {
        append("v=0\r\n")
        append("o=android 0 14 IN IPv4 0.0.0.0\r\n")
        append("s=NVIDIA Streaming Client\r\n")
        append("a=x-ml-general.featureFlags:1 \r\n")
        append("a=x-nv-vqos[0].bitStreamFormat:0 \r\n")
        append("a=x-nv-video[0].clientViewportWd:$width \r\n")
        append("a=x-nv-video[0].clientViewportHt:$height \r\n")
        append("a=x-nv-video[0].maxFPS:$fps \r\n")
        append("a=x-nv-video[0].clientRefreshRateX100:${fps * 100} \r\n")
        append("a=x-nv-video[0].packetSize:1024 \r\n")
        append("a=x-nv-video[0].rateControlMode:4 \r\n")
        append("a=x-nv-video[0].timeoutLengthMs:7000 \r\n")
        append("a=x-nv-video[0].framesWithInvalidRefThreshold:0 \r\n")
        append("a=x-nv-video[0].initialBitrateKbps:$bitrateKbps \r\n")
        append("a=x-nv-video[0].initialPeakBitrateKbps:$bitrateKbps \r\n")
        append("a=x-ml-video.configuredBitrateKbps:$bitrateKbps \r\n")
        append("a=x-nv-vqos[0].bw.minimumBitrateKbps:1000 \r\n")
        append("a=x-nv-vqos[0].bw.maximumBitrateKbps:${bitrateKbps.coerceAtLeast(10000)} \r\n")
        append("a=x-nv-vqos[0].fec.enable:0 \r\n")
        append("a=x-nv-vqos[0].fec.repairPercent:20 \r\n")
        append("a=x-nv-vqos[0].fec.minRequiredFecPackets:2 \r\n")
        append("a=x-nv-vqos[0].drc.enable:0 \r\n")
        append("a=x-nv-vqos[0].qosTrafficType:5 \r\n")
        append("a=x-nv-video[0].videoEncoderSlicesPerFrame:1 \r\n")
        append("a=x-nv-video[0].maxNumReferenceFrames:1 \r\n")
        append("a=x-nv-video[0].dynamicRangeMode:0 \r\n")
        append("a=x-nv-video[0].encoderCscMode:2 \r\n")
        append("a=x-nv-general.featureFlags:135 \r\n")
        append("a=x-nv-general.useReliableUdp:1 \r\n")
        append("a=x-nv-general.enableRecoveryMode:0 \r\n")
        append("a=x-nv-ri.useControlChannel:1 \r\n")
        append("a=x-nv-audio.surround.numChannels:2 \r\n")
        append("a=x-nv-audio.surround.channelMask:3 \r\n")
        append("a=x-nv-audio.surround.enable:0 \r\n")
        append("a=x-nv-audio.surround.AudioQuality:0 \r\n")
        append("a=x-nv-aqos.packetDuration:5 \r\n")
        append("a=x-nv-aqos.qosTrafficType:4 \r\n")
        append("t=0 0\r\n")
        append("m=video $videoPort  \r\n")
      }

    internal fun buildSsPingPacket(pingPayload: String, seq: Int): ByteArray {
      val out = ByteArray(20)
      val ascii = pingPayload.toByteArray(Charsets.US_ASCII)
      val copyLen = minOf(16, ascii.size)
      System.arraycopy(ascii, 0, out, 0, copyLen)
      out[16] = ((seq ushr 24) and 0xFF).toByte()
      out[17] = ((seq ushr 16) and 0xFF).toByte()
      out[18] = ((seq ushr 8) and 0xFF).toByte()
      out[19] = (seq and 0xFF).toByte()
      return out
    }

    fun parseServerPortFromTransport(transportHeader: String?): Int? {
      if (transportHeader.isNullOrBlank()) return null
      val regex = Regex("server_port=(\\d+)", RegexOption.IGNORE_CASE)
      return regex.find(transportHeader)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    internal fun parseDescribeSdp(sdp: String): RtspDescribeInfo {
      var videoPing = ""
      var controlPing = ""
      var audioPing = ""
      var videoPort: Int? = null
      var controlPort: Int? = null
      var currentMedia = ""

      sdp.lineSequence().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.startsWith("m=")) {
          val parts = line.substring(2).split(" ")
          currentMedia = parts.firstOrNull().orEmpty().lowercase()
          val mPort = parts.getOrNull(1)?.toIntOrNull()
          if (mPort != null && mPort > 0) {
            when (currentMedia) {
              "video" -> videoPort = mPort
              "control" -> controlPort = mPort
            }
          }
        } else if (line.contains("pingPayload:", ignoreCase = true)) {
          val valStr = line.substringAfter(':', "").trim()
          when {
            line.contains("video", ignoreCase = true) || currentMedia == "video" -> videoPing = valStr
            line.contains("control", ignoreCase = true) || currentMedia == "control" -> controlPing = valStr
            line.contains("audio", ignoreCase = true) || currentMedia == "audio" -> audioPing = valStr
            videoPing.isEmpty() -> videoPing = valStr
          }
        }
      }
      return RtspDescribeInfo(
        videoPingPayload = videoPing,
        controlPingPayload = controlPing,
        audioPingPayload = audioPing,
        videoPortOverride = videoPort,
        controlPortOverride = controlPort,
      )
    }

    internal fun parseEnetCommands(buf: ByteArray, length: Int): ParsedEnetPacket {
      if (length < 4) return ParsedEnetPacket(null, emptyList())
      val headerPeer = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
      val hasSentTime = (headerPeer and 0x8000) != 0
      val hdrLen = if (hasSentTime) 4 else 2
      if (length < hdrLen) return ParsedEnetPacket(null, emptyList())
      val sentTime =
        if (hasSentTime) ((buf[2].toInt() and 0xFF) shl 8) or (buf[3].toInt() and 0xFF) else null

      val commands = mutableListOf<ParsedEnetCommand>()
      var off = hdrLen
      while (off + 4 <= length) {
        val flagsAndCmd = buf[off].toInt() and 0xFF
        val cmd = flagsAndCmd and 0x0F
        val channel = buf[off + 1].toInt() and 0xFF
        val seq = ((buf[off + 2].toInt() and 0xFF) shl 8) or (buf[off + 3].toInt() and 0xFF)

        val cmdSize =
          when (cmd) {
            1 -> 8 // ACKNOWLEDGE
            2 -> 48 // CONNECT
            3 -> 44 // VERIFY_CONNECT
            4 -> 8 // DISCONNECT
            5 -> 4 // PING
            6 -> { // SEND_RELIABLE
              if (off + 6 > length) break
              val dataLen = ((buf[off + 4].toInt() and 0xFF) shl 8) or (buf[off + 5].toInt() and 0xFF)
              6 + dataLen
            }
            7 -> { // SEND_UNRELIABLE
              if (off + 8 > length) break
              val dataLen = ((buf[off + 6].toInt() and 0xFF) shl 8) or (buf[off + 7].toInt() and 0xFF)
              8 + dataLen
            }
            8 -> { // SEND_FRAGMENT
              if (off + 24 > length) break
              val dataLen = ((buf[off + 4].toInt() and 0xFF) shl 8) or (buf[off + 5].toInt() and 0xFF)
              24 + dataLen
            }
            9 -> { // SEND_UNSEQUENCED
              if (off + 6 > length) break
              val dataLen = ((buf[off + 4].toInt() and 0xFF) shl 8) or (buf[off + 5].toInt() and 0xFF)
              6 + dataLen
            }
            10 -> 12 // BANDWIDTH_LIMIT
            11 -> 16 // THROTTLE_CONFIGURE
            else -> break
          }
        if (off + cmdSize > length) break

        var verifyPeer: Int? = null
        var verifySess: Int? = null
        if (cmd == 3 && off + 8 <= length) {
          verifyPeer = (((buf[off + 4].toInt() and 0xFF) shl 8) or (buf[off + 5].toInt() and 0xFF)) and 0x0FFF
          verifySess = buf[off + 6].toInt() and 0x03
        }
        commands.add(ParsedEnetCommand(cmd, flagsAndCmd and 0xF0, channel, seq, verifyPeer, verifySess))
        off += cmdSize
      }
      return ParsedEnetPacket(sentTime, commands)
    }
  }
}

/**
 * Maps Android hardware/software KeyEvents and Unicode characters to Windows Virtual Key Codes (VK_*)
 * expected by Apollo / Sunshine / Moonlight input listeners.
 */
object ApolloKeyMap {
  const val MOD_SHIFT = 0x01
  const val MOD_CTRL = 0x02
  const val MOD_ALT = 0x04
  const val MOD_META = 0x08

  fun modifiersFromKeyEvent(e: KeyEvent): Int {
    var mask = 0
    if (e.isShiftPressed) mask = mask or MOD_SHIFT
    if (e.isCtrlPressed) mask = mask or MOD_CTRL
    if (e.isAltPressed) mask = mask or MOD_ALT
    if (e.isMetaPressed) mask = mask or MOD_META
    return mask
  }

  fun androidKeyCodeToWindowsVk(keyCode: Int): Int =
    when (keyCode) {
      in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 0x41 + (keyCode - KeyEvent.KEYCODE_A)
      in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 0x30 + (keyCode - KeyEvent.KEYCODE_0)
      in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 0x70 + (keyCode - KeyEvent.KEYCODE_F1)
      KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 0x0D
      KeyEvent.KEYCODE_DEL -> 0x08 // Backspace
      KeyEvent.KEYCODE_FORWARD_DEL -> 0x2E // Delete
      KeyEvent.KEYCODE_TAB -> 0x09
      KeyEvent.KEYCODE_ESCAPE -> 0x1B
      KeyEvent.KEYCODE_SPACE -> 0x20
      KeyEvent.KEYCODE_INSERT -> 0x2D
      KeyEvent.KEYCODE_MOVE_HOME -> 0x24
      KeyEvent.KEYCODE_MOVE_END -> 0x23
      KeyEvent.KEYCODE_PAGE_UP -> 0x21
      KeyEvent.KEYCODE_PAGE_DOWN -> 0x22
      KeyEvent.KEYCODE_DPAD_LEFT -> 0x25
      KeyEvent.KEYCODE_DPAD_UP -> 0x26
      KeyEvent.KEYCODE_DPAD_RIGHT -> 0x27
      KeyEvent.KEYCODE_DPAD_DOWN -> 0x28
      KeyEvent.KEYCODE_SHIFT_LEFT -> 0xA0
      KeyEvent.KEYCODE_SHIFT_RIGHT -> 0xA1
      KeyEvent.KEYCODE_CTRL_LEFT -> 0xA2
      KeyEvent.KEYCODE_CTRL_RIGHT -> 0xA3
      KeyEvent.KEYCODE_ALT_LEFT -> 0xA4
      KeyEvent.KEYCODE_ALT_RIGHT -> 0xA5
      KeyEvent.KEYCODE_META_LEFT -> 0x5B
      KeyEvent.KEYCODE_META_RIGHT -> 0x5C
      KeyEvent.KEYCODE_CAPS_LOCK -> 0x14
      KeyEvent.KEYCODE_MINUS -> 0xBD
      KeyEvent.KEYCODE_EQUALS -> 0xBB
      KeyEvent.KEYCODE_LEFT_BRACKET -> 0xDB
      KeyEvent.KEYCODE_RIGHT_BRACKET -> 0xDD
      KeyEvent.KEYCODE_BACKSLASH -> 0xDC
      KeyEvent.KEYCODE_SEMICOLON -> 0xBA
      KeyEvent.KEYCODE_APOSTROPHE -> 0xDE
      KeyEvent.KEYCODE_GRAVE -> 0xC0
      KeyEvent.KEYCODE_COMMA -> 0xBC
      KeyEvent.KEYCODE_PERIOD -> 0xBE
      KeyEvent.KEYCODE_SLASH -> 0xBF
      KeyEvent.KEYCODE_SYSRQ -> 0x2C
      else -> 0
    }

  /** Converts a printable character into `(vkCode, needsShift)` for soft-keyboard input. */
  fun charToWindowsVk(ch: Char): Pair<Int, Boolean> =
    when (ch) {
      in 'a'..'z' -> (0x41 + (ch - 'a')) to false
      in 'A'..'Z' -> (0x41 + (ch - 'A')) to true
      in '0'..'9' -> (0x30 + (ch - '0')) to false
      ' ' -> 0x20 to false
      '\n' -> 0x0D to false
      '-' -> 0xBD to false
      '_' -> 0xBD to true
      '=' -> 0xBB to false
      '+' -> 0xBB to true
      '/' -> 0xBF to false
      '?' -> 0xBF to true
      '.' -> 0xBE to false
      '>' -> 0xBE to true
      ',' -> 0xBC to false
      '<' -> 0xBC to true
      ';' -> 0xBA to false
      ':' -> 0xBA to true
      '\'' -> 0xDE to false
      '"' -> 0xDE to true
      '!' -> 0x31 to true
      '@' -> 0x32 to true
      '#' -> 0x33 to true
      '$' -> 0x34 to true
      '%' -> 0x35 to true
      '^' -> 0x36 to true
      '&' -> 0x37 to true
      '*' -> 0x38 to true
      '(' -> 0x39 to true
      ')' -> 0x30 to true
      else -> 0 to false
    }
}
