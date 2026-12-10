package com.example.webrtc

import android.annotation.SuppressLint
import android.content.Context
import com.example.apollo.ApolloArtemisClient
import com.example.model.WebRtcSignalingMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.bouncycastle.util.encoders.Base64 as BcBase64
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import java.net.URI
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

enum class WebRtcPhase(val label: String) {
  IDLE("Idle"),
  SIGNALING("Signaling…"),
  GATHERING_ICE("Gathering ICE…"),
  CONNECTING("Connecting P2P…"),
  CONNECTED("Live WebRTC"),
  ERROR("WebRTC Error"),
}

data class WebRtcConfig(
  val signalingUrl: String = "",
  val signalingMode: WebRtcSignalingMode = WebRtcSignalingMode.WEBSOCKET,
  val stunUrl: String = "stun:stun.l.google.com:19302",
  val turnUrl: String = "",
  val turnUsername: String = "",
  val turnCredential: String = "",
  val authToken: String = "",
  val preferredCodec: String = "H264",
  val forceTurnRelay: Boolean = false,
  val createOfferOnConnect: Boolean = true,
  val allowSelfSignedLanTls: Boolean = true,
)

data class WebRtcUiState(
  val phase: WebRtcPhase = WebRtcPhase.IDLE,
  val iceConnectionState: String = "NEW",
  val iceGatheringState: String = "NEW",
  val peerConnectionState: String = "NEW",
  val dataChannelState: String = "CLOSED",
  val dataChannelLabel: String = "",
  val framesRendered: Long = 0L,
  val videoWidth: Int = 1280,
  val videoHeight: Int = 720,
  val remoteAudioActive: Boolean = false,
  val candidatesGathered: Int = 0,
  val localSdpText: String = "",
  val localSdpType: String = "",
  val signalingSummary: String = "",
  val errorMessage: String? = null,
)

internal sealed interface ParsedSignalingMessage {
  data class Sdp(val type: String, val sdp: String) : ParsedSignalingMessage
  data class Candidate(
    val sdpMid: String,
    val sdpMLineIndex: Int,
    val candidate: String,
  ) : ParsedSignalingMessage
  data class Ping(val raw: String) : ParsedSignalingMessage
  data class ErrorNotice(val message: String) : ParsedSignalingMessage
  data object Unknown : ParsedSignalingMessage
}

/**
 * Full-stack native Android WebRTC stream + DataChannel HID session.
 * Supports WebSocket Trickle-ICE, WHEP HTTP POST/DELETE, Manual SDP exchange,
 * STUN/TURN + Tailscale NAT traversal, SDP codec prioritization, and desktop mouse/keyboard control.
 */
class WebRtcSession(
  private val context: Context,
  private val config: WebRtcConfig,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val _state = MutableStateFlow(WebRtcUiState())
  val state: StateFlow<WebRtcUiState> = _state.asStateFlow()

  private val sdpLock = Any()
  private val stopped = AtomicBoolean(false)
  private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
  private var remoteDescriptionSet = false
  private var iceCompleteSignal = CompletableDeferred<Unit>()

  @Volatile
  private var peerConnection: PeerConnection? = null

  @Volatile
  private var clientDataChannel: DataChannel? = null

  @Volatile
  private var remoteDataChannel: DataChannel? = null

  @Volatile
  private var remoteVideoTrack: VideoTrack? = null

  @Volatile
  private var attachedSink: VideoSink? = null

  @Volatile
  private var okHttpClient: OkHttpClient? = null

  @Volatile
  private var webSocket: WebSocket? = null

  @Volatile
  private var whepResourceUrl: String? = null

  fun attachVideoSink(sink: VideoSink?) {
    synchronized(sdpLock) {
      val prev = attachedSink
      val track = remoteVideoTrack
      if (track != null && prev != null && prev !== sink) {
        runCatching { track.removeSink(prev) }
      }
      attachedSink = sink
      if (track != null && sink != null) {
        runCatching { track.addSink(sink) }
      }
    }
  }

  fun onVideoFrameRendered(width: Int, height: Int) {
    val prev = _state.value
    val nextFrames = prev.framesRendered + 1
    if (nextFrames == 1L || nextFrames % 15L == 0L || width != prev.videoWidth || height != prev.videoHeight) {
      _state.update {
        it.copy(
          framesRendered = nextFrames,
          videoWidth = if (width > 0) width else it.videoWidth,
          videoHeight = if (height > 0) height else it.videoHeight,
          phase = WebRtcPhase.CONNECTED,
          errorMessage = null,
        )
      }
    }
  }

  fun start() {
    if (stopped.get() || peerConnection != null) return
    scope.launch {
      try {
        _state.update {
          it.copy(
            phase = WebRtcPhase.SIGNALING,
            signalingSummary = "Initializing WebRTC engine…",
            errorMessage = null,
          )
        }

        val (factory, _) = WebRtcEngine.ensureInitialized(context)
        val iceServers =
          buildIceServers(
            stunUrl = config.stunUrl,
            turnUrl = config.turnUrl,
            turnUser = config.turnUsername,
            turnPass = config.turnCredential,
          )
        val rtcConfig =
          PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceCandidatePoolSize = 4
            iceTransportsType =
              if (config.forceTurnRelay) PeerConnection.IceTransportsType.RELAY
              else PeerConnection.IceTransportsType.ALL
          }

        val pc =
          factory.createPeerConnection(rtcConfig, createPeerObserver())
            ?: throw IllegalStateException("PeerConnectionFactory.createPeerConnection returned null")
        peerConnection = pc

        // Receive desktop audio & video streams by default without requiring camera/mic capture
        pc.addTransceiver(
          MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
          RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY),
        )
        pc.addTransceiver(
          MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
          RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY),
        )

        // Pre-create reliable HID input DataChannel before creating SDP offer
        val dcInit = DataChannel.Init().apply { ordered = true }
        pc.createDataChannel("input", dcInit)?.let { dc ->
          clientDataChannel = dc
          registerDataChannelObserver(dc)
        }

        okHttpClient =
          buildSignalingOkHttpClient(
            urlStr = config.signalingUrl,
            allowSelfSignedLanTls = config.allowSelfSignedLanTls,
          )

        when (config.signalingMode) {
          WebRtcSignalingMode.WEBSOCKET -> startWebSocketSignaling(pc)
          WebRtcSignalingMode.WHEP_HTTP -> startWhepSignaling(pc)
          WebRtcSignalingMode.MANUAL_SDP -> startManualOfferGathering(pc)
        }
      } catch (t: Throwable) {
        failSession("WebRTC init failed: ${t.message ?: t::class.java.simpleName}")
      }
    }
  }

  fun restartIce() {
    val pc = peerConnection ?: return
    scope.launch {
      runCatching {
        pc.restartIce()
        val constraints = MediaConstraints().apply {
          mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        }
        val offer = createOfferSuspend(pc, constraints) ?: return@runCatching
        val munged =
          SessionDescription(
            offer.type,
            preferCodecInSdp(offer.description, "video", config.preferredCodec),
          )
        setLocalDescriptionSuspend(pc, munged)
        updateLocalSdpSnapshot(pc)
        if (config.signalingMode == WebRtcSignalingMode.WEBSOCKET) {
          sendWsJson(
            JSONObject().apply {
              put("type", "offer")
              put("sdp", pc.localDescription?.description ?: munged.description)
            }
          )
        }
      }
    }
  }

  fun applyManualRemoteInput(rawText: String) {
    val pc = peerConnection ?: return
    val trimmed = rawText.trim()
    if (trimmed.isEmpty()) return
    scope.launch {
      when (val parsed = parseSignalingPayload(trimmed, fallbackAnswerIfLocalOffer = pc.signalingState() == PeerConnection.SignalingState.HAVE_LOCAL_OFFER)) {
        is ParsedSignalingMessage.Sdp -> handleIncomingSdp(pc, parsed.type, parsed.sdp, sendReplyOverWs = false)
        is ParsedSignalingMessage.Candidate -> handleIncomingCandidate(pc, parsed)
        is ParsedSignalingMessage.ErrorNotice -> failSession(parsed.message)
        else -> failSession("Unrecognized SDP or JSON signaling payload")
      }
    }
  }

  fun requestKeyframe() {
    sendControlJson(JSONObject().apply { put("type", "keyframe") })
    if (config.signalingMode == WebRtcSignalingMode.WEBSOCKET) {
      sendWsJson(JSONObject().apply { put("type", "keyframe") })
    }
  }

  fun sendMouseAbsolute(x: Int, y: Int, refW: Int = 1280, refH: Int = 720) {
    sendControlJson(
      JSONObject().apply {
        put("type", "mouse_move")
        put("mode", "abs")
        put("x", x.coerceIn(0, refW.coerceAtLeast(1)))
        put("y", y.coerceIn(0, refH.coerceAtLeast(1)))
        put("w", refW.coerceAtLeast(1))
        put("h", refH.coerceAtLeast(1))
      }
    )
  }

  fun sendMouseRelative(dx: Int, dy: Int) {
    sendControlJson(
      JSONObject().apply {
        put("type", "mouse_move")
        put("mode", "rel")
        put("dx", dx)
        put("dy", dy)
      }
    )
  }

  fun sendMouseButton(button: Int, down: Boolean) {
    // 1=Left, 2=Middle, 3=Right
    sendControlJson(
      JSONObject().apply {
        put("type", "mouse_btn")
        put("button", button)
        put("down", down)
      }
    )
  }

  fun sendMouseScroll(notchesY: Int) {
    sendControlJson(
      JSONObject().apply {
        put("type", "wheel")
        put("dy", notchesY * 120)
        put("notches", notchesY)
      }
    )
  }

  fun sendKey(windowsVk: Int, down: Boolean, modifiersMask: Int = 0) {
    if (windowsVk <= 0) return
    sendControlJson(
      JSONObject().apply {
        put("type", "key")
        put("vk", windowsVk)
        put("down", down)
        put("mods", modifiersMask)
      }
    )
  }

  fun tapKey(windowsVk: Int, modifiersMask: Int = 0) {
    sendKey(windowsVk, down = true, modifiersMask = modifiersMask)
    sendKey(windowsVk, down = false, modifiersMask = modifiersMask)
  }

  private fun sendControlJson(obj: JSONObject) {
    val dc =
      remoteDataChannel?.takeIf { it.state() == DataChannel.State.OPEN }
        ?: clientDataChannel?.takeIf { it.state() == DataChannel.State.OPEN }
        ?: return
    val bytes = obj.toString().toByteArray(Charsets.UTF_8)
    val buf = ByteBuffer.wrap(bytes)
    runCatching { dc.send(DataChannel.Buffer(buf, false)) }
  }

  private suspend fun startWebSocketSignaling(pc: PeerConnection) {
    val rawUrl = config.signalingUrl.trim()
    val wsUrl =
      when {
        rawUrl.startsWith("ws://", true) || rawUrl.startsWith("wss://", true) -> rawUrl
        rawUrl.startsWith("https://", true) -> "wss://" + rawUrl.removePrefix("https://")
        rawUrl.startsWith("http://", true) -> "ws://" + rawUrl.removePrefix("http://")
        rawUrl.isNotEmpty() -> "ws://$rawUrl"
        else -> {
          failSession("WebSocket signaling URL is empty")
          return
        }
      }

    val client = okHttpClient ?: return
    val reqBuilder = Request.Builder().url(wsUrl)
    formatAuthHeader(config.authToken)?.let { reqBuilder.header("Authorization", it) }

    _state.update {
      it.copy(
        phase = WebRtcPhase.SIGNALING,
        signalingSummary = "Connecting WebSocket $wsUrl",
      )
    }

    webSocket =
      client.newWebSocket(
        reqBuilder.build(),
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            if (stopped.get()) return
            _state.update {
              it.copy(
                phase = WebRtcPhase.GATHERING_ICE,
                signalingSummary = "WS connected • ${if (config.createOfferOnConnect) "Sending Offer" else "Awaiting Offer"}",
              )
            }
            if (config.createOfferOnConnect) {
              scope.launch { createAndSendOffer(pc, overWebSocket = true) }
            } else {
              sendWsJson(JSONObject().apply { put("type", "hello"); put("role", "viewer") })
            }
          }

          override fun onMessage(webSocket: WebSocket, text: String) {
            if (stopped.get()) return
            scope.launch {
              when (
                val parsed =
                  parseSignalingPayload(
                    rawText = text,
                    fallbackAnswerIfLocalOffer = pc.signalingState() == PeerConnection.SignalingState.HAVE_LOCAL_OFFER,
                  )
              ) {
                is ParsedSignalingMessage.Sdp -> handleIncomingSdp(pc, parsed.type, parsed.sdp, sendReplyOverWs = true)
                is ParsedSignalingMessage.Candidate -> handleIncomingCandidate(pc, parsed)
                is ParsedSignalingMessage.Ping -> sendWsJson(JSONObject().apply { put("type", "pong") })
                is ParsedSignalingMessage.ErrorNotice -> failSession("Signaling error: ${parsed.message}")
                ParsedSignalingMessage.Unknown -> Unit
              }
            }
          }

          override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (stopped.get()) return
            val httpHint = response?.let { " (HTTP ${it.code})" }.orEmpty()
            failSession("WebSocket failed$httpHint: ${t.message ?: t::class.java.simpleName}")
          }

          override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (!stopped.get() && _state.value.phase != WebRtcPhase.CONNECTED) {
              failSession("WebSocket closed ($code ${reason.ifBlank { "no reason" }})")
            }
          }
        },
      )
  }

  private suspend fun startWhepSignaling(pc: PeerConnection) {
    val rawUrl = config.signalingUrl.trim()
    val httpUrl =
      when {
        rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true) -> rawUrl
        rawUrl.isNotEmpty() -> "http://$rawUrl"
        else -> {
          failSession("WHEP URL is empty")
          return
        }
      }

    _state.update {
      it.copy(phase = WebRtcPhase.GATHERING_ICE, signalingSummary = "Gathering ICE for WHEP…")
    }
    createOfferAndAwaitIce(pc)
    val fullOfferSdp = pc.localDescription?.description
    if (fullOfferSdp.isNullOrBlank()) {
      failSession("Failed to build local SDP Offer for WHEP")
      return
    }

    _state.update {
      it.copy(phase = WebRtcPhase.SIGNALING, signalingSummary = "POST SDP -> $httpUrl")
    }

    val client = okHttpClient ?: return
    val mediaType = "application/sdp".toMediaType()
    val reqBuilder =
      Request.Builder()
        .url(httpUrl)
        .post(fullOfferSdp.toRequestBody(mediaType))
        .header("Accept", "application/sdp")
    formatAuthHeader(config.authToken)?.let { reqBuilder.header("Authorization", it) }

    client.newCall(reqBuilder.build()).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        failSession("WHEP HTTP ${resp.code}: ${body.take(120).ifBlank { resp.message }}")
        return
      }
      resp.header("Location")?.let { loc ->
        whepResourceUrl =
          runCatching { URI(httpUrl).resolve(loc).toString() }.getOrNull()
      }
      if (body.isBlank()) {
        failSession("WHEP server returned empty SDP answer")
        return
      }
      val answerSdp =
        if (body.trimStart().startsWith("{")) {
          (parseSignalingPayload(body, fallbackAnswerIfLocalOffer = true) as? ParsedSignalingMessage.Sdp)?.sdp ?: body
        } else {
          body
        }
      handleIncomingSdp(pc, "answer", answerSdp, sendReplyOverWs = false)
    }
  }

  private suspend fun startManualOfferGathering(pc: PeerConnection) {
    _state.update {
      it.copy(phase = WebRtcPhase.GATHERING_ICE, signalingSummary = "Gathering local SDP Offer…")
    }
    createOfferAndAwaitIce(pc)
    updateLocalSdpSnapshot(pc)
    _state.update {
      it.copy(
        phase = WebRtcPhase.SIGNALING,
        signalingSummary = "Copy Local Offer -> Paste Remote Answer in SDP bar",
      )
    }
  }

  private suspend fun createOfferAndAwaitIce(pc: PeerConnection) {
    synchronized(sdpLock) {
      iceCompleteSignal = CompletableDeferred()
    }
    val offer = createOfferSuspend(pc, defaultMediaConstraints())
      ?: throw IllegalStateException("createOffer failed")
    val munged =
      SessionDescription(
        offer.type,
        preferCodecInSdp(offer.description, "video", config.preferredCodec),
      )
    setLocalDescriptionSuspend(pc, munged)
    // Wait for ICE gathering to finish (or up to 2.2s if STUN is unreachable on offline LAN)
    withTimeoutOrNull(2_200L) { iceCompleteSignal.await() }
    updateLocalSdpSnapshot(pc)
  }

  private suspend fun createAndSendOffer(pc: PeerConnection, overWebSocket: Boolean) {
    val offer = createOfferSuspend(pc, defaultMediaConstraints()) ?: return
    val munged =
      SessionDescription(
        offer.type,
        preferCodecInSdp(offer.description, "video", config.preferredCodec),
      )
    setLocalDescriptionSuspend(pc, munged)
    updateLocalSdpSnapshot(pc)
    if (overWebSocket) {
      sendWsJson(
        JSONObject().apply {
          put("type", "offer")
          put("sdp", pc.localDescription?.description ?: munged.description)
        }
      )
    }
  }

  private suspend fun handleIncomingSdp(
    pc: PeerConnection,
    rawType: String,
    rawSdp: String,
    sendReplyOverWs: Boolean,
  ) {
    val sdpType =
      when (rawType.lowercase()) {
        "offer" -> SessionDescription.Type.OFFER
        "pranswer" -> SessionDescription.Type.PRANSWER
        else -> SessionDescription.Type.ANSWER
      }
    val adjustedSdp = preferCodecInSdp(rawSdp, "video", config.preferredCodec)

    // Roll back pending local offer gracefully if remote peer simultaneously sent an Offer (callee glare)
    if (sdpType == SessionDescription.Type.OFFER && pc.signalingState() == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
      runCatching { setLocalDescriptionSuspend(pc, SessionDescription(SessionDescription.Type.ROLLBACK, "")) }
    }

    val ok = setRemoteDescriptionSuspend(pc, SessionDescription(sdpType, adjustedSdp))
    if (!ok) {
      failSession("Failed to apply remote ${sdpType.canonicalForm()} SDP")
      return
    }
    drainPendingCandidates(pc)

    if (sdpType == SessionDescription.Type.OFFER) {
      val answer = createAnswerSuspend(pc, defaultMediaConstraints())
      if (answer == null) {
        failSession("Failed to create SDP Answer")
        return
      }
      val mungedAns =
        SessionDescription(
          answer.type,
          preferCodecInSdp(answer.description, "video", config.preferredCodec),
        )
      setLocalDescriptionSuspend(pc, mungedAns)
      updateLocalSdpSnapshot(pc)
      if (sendReplyOverWs) {
        sendWsJson(
          JSONObject().apply {
            put("type", "answer")
            put("sdp", pc.localDescription?.description ?: mungedAns.description)
          }
        )
      }
    }

    _state.update {
      it.copy(
        phase =
          if (it.phase == WebRtcPhase.CONNECTED) WebRtcPhase.CONNECTED
          else WebRtcPhase.CONNECTING,
        signalingSummary = "Remote ${sdpType.canonicalForm()} set • Establishing ICE",
      )
    }
  }

  private fun handleIncomingCandidate(pc: PeerConnection, msg: ParsedSignalingMessage.Candidate) {
    val ice = IceCandidate(msg.sdpMid, msg.sdpMLineIndex, msg.candidate)
    synchronized(sdpLock) {
      if (remoteDescriptionSet) {
        pc.addIceCandidate(ice)
      } else {
        pendingRemoteCandidates.add(ice)
      }
    }
  }

  private fun drainPendingCandidates(pc: PeerConnection) {
    synchronized(sdpLock) {
      remoteDescriptionSet = true
      pendingRemoteCandidates.forEach { pc.addIceCandidate(it) }
      pendingRemoteCandidates.clear()
    }
  }

  private fun createPeerObserver(): PeerConnection.Observer =
    object : PeerConnection.Observer {
      override fun onSignalingChange(newState: PeerConnection.SignalingState?) = Unit

      override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
        val label = newState?.name ?: "UNKNOWN"
        _state.update { cur ->
          val nextPhase =
            when (newState) {
              PeerConnection.IceConnectionState.CONNECTED,
              PeerConnection.IceConnectionState.COMPLETED -> WebRtcPhase.CONNECTED
              PeerConnection.IceConnectionState.FAILED -> WebRtcPhase.ERROR
              PeerConnection.IceConnectionState.CHECKING ->
                if (cur.phase == WebRtcPhase.CONNECTED) WebRtcPhase.CONNECTED else WebRtcPhase.CONNECTING
              else -> cur.phase
            }
          val err =
            if (newState == PeerConnection.IceConnectionState.FAILED) {
              "ICE failed — configure TURN or check Tailscale/UDP firewall, then tap ICE↻"
            } else {
              cur.errorMessage
            }
          cur.copy(iceConnectionState = label, phase = nextPhase, errorMessage = err)
        }
      }

      override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
        val label = newState?.name ?: "UNKNOWN"
        _state.update { cur ->
          val nextPhase =
            when (newState) {
              PeerConnection.PeerConnectionState.CONNECTED -> WebRtcPhase.CONNECTED
              PeerConnection.PeerConnectionState.FAILED -> WebRtcPhase.ERROR
              else -> cur.phase
            }
          cur.copy(peerConnectionState = label, phase = nextPhase)
        }
      }

      override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

      override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {
        val label = newState?.name ?: "UNKNOWN"
        _state.update { it.copy(iceGatheringState = label) }
        if (newState == PeerConnection.IceGatheringState.COMPLETE) {
          iceCompleteSignal.complete(Unit)
          peerConnection?.let { updateLocalSdpSnapshot(it) }
        }
      }

      override fun onIceCandidate(candidate: IceCandidate?) {
        candidate ?: return
        _state.update { it.copy(candidatesGathered = it.candidatesGathered + 1) }
        peerConnection?.let { updateLocalSdpSnapshot(it) }
        if (config.signalingMode == WebRtcSignalingMode.WEBSOCKET) {
          sendWsJson(
            JSONObject().apply {
              put("type", "candidate")
              put(
                "candidate",
                JSONObject().apply {
                  put("sdpMid", candidate.sdpMid ?: "0")
                  put("sdpMLineIndex", candidate.sdpMLineIndex)
                  put("candidate", candidate.sdp)
                },
              )
            }
          )
        }
      }

      override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

      override fun onAddStream(stream: MediaStream?) {
        stream ?: return
        stream.videoTracks.firstOrNull()?.let { bindRemoteVideoTrack(it) }
        stream.audioTracks.firstOrNull()?.let {
          it.setEnabled(true)
          _state.update { s -> s.copy(remoteAudioActive = true) }
        }
      }

      override fun onRemoveStream(stream: MediaStream?) = Unit

      override fun onTrack(transceiver: RtpTransceiver?) {
        val track = transceiver?.receiver?.track() ?: return
        when (track) {
          is VideoTrack -> bindRemoteVideoTrack(track)
          is org.webrtc.AudioTrack -> {
            track.setEnabled(true)
            _state.update { it.copy(remoteAudioActive = true) }
          }
        }
      }

      override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) {
        val track = receiver?.track() ?: return
        if (track is VideoTrack) bindRemoteVideoTrack(track)
        if (track is org.webrtc.AudioTrack) {
          track.setEnabled(true)
          _state.update { it.copy(remoteAudioActive = true) }
        }
      }

      override fun onDataChannel(dc: DataChannel?) {
        dc ?: return
        remoteDataChannel = dc
        registerDataChannelObserver(dc)
      }

      override fun onRenegotiationNeeded() = Unit
    }

  private fun bindRemoteVideoTrack(track: VideoTrack) {
    synchronized(sdpLock) {
      val sink = attachedSink
      val prevTrack = remoteVideoTrack
      if (prevTrack != null && prevTrack !== track && sink != null) {
        runCatching { prevTrack.removeSink(sink) }
      }
      remoteVideoTrack = track
      track.setEnabled(true)
      if (sink != null) {
        runCatching { track.addSink(sink) }
      }
    }
  }

  private fun registerDataChannelObserver(dc: DataChannel) {
    _state.update { it.copy(dataChannelState = dc.state().name, dataChannelLabel = dc.label()) }
    dc.registerObserver(
      object : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) = Unit

        override fun onStateChange() {
          _state.update {
            it.copy(
              dataChannelState = dc.state().name,
              dataChannelLabel = dc.label(),
            )
          }
        }

        override fun onMessage(buffer: DataChannel.Buffer?) = Unit
      }
    )
  }

  private fun updateLocalSdpSnapshot(pc: PeerConnection) {
    val local = pc.localDescription ?: return
    _state.update {
      it.copy(
        localSdpText = local.description,
        localSdpType = local.type.canonicalForm(),
      )
    }
  }

  private fun sendWsJson(obj: JSONObject) {
    runCatching { webSocket?.send(obj.toString()) }
  }

  private fun failSession(message: String) {
    _state.update {
      it.copy(
        phase = WebRtcPhase.ERROR,
        errorMessage = message,
      )
    }
  }

  fun stop() {
    if (!stopped.compareAndSet(false, true)) return
    val deleteUrl = whepResourceUrl
    val client = okHttpClient
    runCatching { webSocket?.close(1000, "closed") }
    webSocket = null

    if (!deleteUrl.isNullOrBlank() && client != null) {
      CoroutineScope(Dispatchers.IO).launch {
        runCatching {
          val req = Request.Builder().url(deleteUrl).delete().apply {
            formatAuthHeader(config.authToken)?.let { header("Authorization", it) }
          }.build()
          client.newCall(req).execute().close()
        }
      }
    }

    synchronized(sdpLock) {
      val track = remoteVideoTrack
      val sink = attachedSink
      if (track != null && sink != null) {
        runCatching { track.removeSink(sink) }
      }
      remoteVideoTrack = null
      attachedSink = null
    }
    runCatching { clientDataChannel?.close() }
    runCatching { remoteDataChannel?.close() }
    runCatching { peerConnection?.close() }
    runCatching { peerConnection?.dispose() }
    peerConnection = null
    runCatching { client?.dispatcher?.executorService?.shutdown() }
    okHttpClient = null
    scope.cancel()
  }

  private fun defaultMediaConstraints(): MediaConstraints =
    MediaConstraints().apply {
      mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
      mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
    }

  private suspend fun createOfferSuspend(pc: PeerConnection, constraints: MediaConstraints): SessionDescription? {
    val def = CompletableDeferred<SessionDescription?>()
    pc.createOffer(
      object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) { def.complete(sdp) }
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(err: String?) { def.complete(null) }
        override fun onSetFailure(err: String?) = Unit
      },
      constraints,
    )
    return def.await()
  }

  private suspend fun createAnswerSuspend(pc: PeerConnection, constraints: MediaConstraints): SessionDescription? {
    val def = CompletableDeferred<SessionDescription?>()
    pc.createAnswer(
      object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) { def.complete(sdp) }
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(err: String?) { def.complete(null) }
        override fun onSetFailure(err: String?) = Unit
      },
      constraints,
    )
    return def.await()
  }

  private suspend fun setLocalDescriptionSuspend(pc: PeerConnection, sdp: SessionDescription): Boolean {
    val def = CompletableDeferred<Boolean>()
    pc.setLocalDescription(
      object : SdpObserver {
        override fun onCreateSuccess(p0: SessionDescription?) = Unit
        override fun onSetSuccess() { def.complete(true) }
        override fun onCreateFailure(err: String?) = Unit
        override fun onSetFailure(err: String?) { def.complete(false) }
      },
      sdp,
    )
    return def.await()
  }

  private suspend fun setRemoteDescriptionSuspend(pc: PeerConnection, sdp: SessionDescription): Boolean {
    val def = CompletableDeferred<Boolean>()
    pc.setRemoteDescription(
      object : SdpObserver {
        override fun onCreateSuccess(p0: SessionDescription?) = Unit
        override fun onSetSuccess() { def.complete(true) }
        override fun onCreateFailure(err: String?) = Unit
        override fun onSetFailure(err: String?) { def.complete(false) }
      },
      sdp,
    )
    return def.await()
  }

  companion object {
    val DEFAULT_STUN_URLS =
      listOf(
        "stun:stun.l.google.com:19302",
        "stun:stun1.l.google.com:19302",
        "stun:stun.cloudflare.com:3478",
      )

    fun buildIceServers(
      stunUrl: String,
      turnUrl: String = "",
      turnUser: String = "",
      turnPass: String = "",
    ): List<PeerConnection.IceServer> {
      val list = mutableListOf<PeerConnection.IceServer>()
      val stunEntries =
        stunUrl.split(',', ' ', '\n')
          .map { it.trim() }
          .filter { it.isNotEmpty() }
      val allStuns = (stunEntries + DEFAULT_STUN_URLS).distinct()
      allStuns.forEach { uri ->
        list.add(PeerConnection.IceServer.builder(uri).createIceServer())
      }
      val cleanTurn = turnUrl.trim()
      if (cleanTurn.isNotEmpty()) {
        cleanTurn.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.forEach { tUri ->
          val b = PeerConnection.IceServer.builder(tUri)
          if (turnUser.isNotBlank()) b.setUsername(turnUser.trim())
          if (turnPass.isNotBlank()) b.setPassword(turnPass)
          list.add(b.createIceServer())
        }
      }
      return list
    }

    /**
     * Reorders payload types on `m=<mediaType>` so [codecName] (and its RTX payload types)
     * appear first, preferring hardware-accelerated decoding (e.g. H264) on mobile devices.
     */
    fun preferCodecInSdp(
      sdp: String,
      mediaType: String = "video",
      codecName: String = "H264",
    ): String {
      if (codecName.equals("AUTO", ignoreCase = true) || codecName.isBlank()) return sdp
      val lineEnding = if (sdp.contains("\r\n")) "\r\n" else "\n"
      val lines = sdp.split("\r\n", "\n").toMutableList()
      var mLineIndex = -1
      for (i in lines.indices) {
        if (lines[i].startsWith("m=$mediaType ")) {
          mLineIndex = i
          break
        }
      }
      if (mLineIndex < 0) return sdp

      val targetPts = mutableListOf<String>()
      val rtxForApt = mutableMapOf<String, MutableList<String>>()
      val rtpmapRegex = Regex("^a=rtpmap:(\\d+)\\s+([^/\\s]+)/", RegexOption.IGNORE_CASE)
      val aptRegex = Regex("^a=fmtp:(\\d+)\\s+.*apt=(\\d+)", RegexOption.IGNORE_CASE)

      for (i in (mLineIndex + 1) until lines.size) {
        val l = lines[i]
        if (l.startsWith("m=")) break
        rtpmapRegex.find(l)?.let { m ->
          val pt = m.groupValues[1]
          val name = m.groupValues[2]
          if (name.equals(codecName, ignoreCase = true)) {
            targetPts.add(pt)
          }
        }
        aptRegex.find(l)?.let { m ->
          val rtxPt = m.groupValues[1]
          val apt = m.groupValues[2]
          rtxForApt.getOrPut(apt) { mutableListOf() }.add(rtxPt)
        }
      }
      if (targetPts.isEmpty()) return sdp

      val parts = lines[mLineIndex].trim().split(Regex("\\s+"))
      if (parts.size <= 3) return sdp
      val headerPrefix = parts.take(3)
      val existingPts = parts.drop(3)

      val prioritized = mutableListOf<String>()
      targetPts.forEach { pt ->
        if (pt in existingPts && pt !in prioritized) {
          prioritized.add(pt)
          rtxForApt[pt]?.forEach { rtx ->
            if (rtx in existingPts && rtx !in prioritized) prioritized.add(rtx)
          }
        }
      }
      val remaining = existingPts.filter { it !in prioritized }
      lines[mLineIndex] = (headerPrefix + prioritized + remaining).joinToString(" ")
      return lines.joinToString(lineEnding)
    }

    internal fun parseSignalingPayload(
      rawText: String,
      fallbackAnswerIfLocalOffer: Boolean = false,
    ): ParsedSignalingMessage {
      val trimmed = rawText.trim()
      if (trimmed.isEmpty()) return ParsedSignalingMessage.Unknown
      if (trimmed.startsWith("v=0")) {
        val guessedType = if (fallbackAnswerIfLocalOffer) "answer" else "offer"
        return ParsedSignalingMessage.Sdp(guessedType, trimmed)
      }
      return runCatching {
        val json = JSONObject(trimmed)
        val nested = json.optJSONObject("data") ?: json.optJSONObject("payload") ?: json
        val rawType = nested.optString("type", json.optString("type")).lowercase()
        when (rawType) {
          "ping" -> ParsedSignalingMessage.Ping(trimmed)
          "error" -> ParsedSignalingMessage.ErrorNotice(nested.optString("message", nested.optString("error", trimmed)))
          "offer", "answer", "pranswer" -> {
            val sdpObj = nested.optJSONObject("sdp")
            val sdpStr = sdpObj?.optString("sdp") ?: nested.optString("sdp")
            if (sdpStr.isNotBlank()) ParsedSignalingMessage.Sdp(rawType, sdpStr)
            else ParsedSignalingMessage.Unknown
          }
          "sdp" -> {
            val sdpObj = nested.optJSONObject("sdp")
            val subType = (sdpObj?.optString("type") ?: nested.optString("sdpType", if (fallbackAnswerIfLocalOffer) "answer" else "offer")).lowercase()
            val sdpStr = sdpObj?.optString("sdp") ?: nested.optString("sdp")
            if (sdpStr.isNotBlank()) ParsedSignalingMessage.Sdp(subType, sdpStr)
            else ParsedSignalingMessage.Unknown
          }
          "candidate", "ice" -> {
            val candObj = nested.optJSONObject("candidate") ?: nested.optJSONObject("ice") ?: nested
            val candLine = candObj.optString("candidate")
            val sdpMid = candObj.optString("sdpMid", "0")
            val mLineIdx = candObj.optInt("sdpMLineIndex", 0)
            if (candLine.isNotBlank()) ParsedSignalingMessage.Candidate(sdpMid, mLineIdx, candLine)
            else ParsedSignalingMessage.Unknown
          }
          else -> {
            val sdpObj = nested.optJSONObject("sdp")
            if (sdpObj != null && sdpObj.has("sdp")) {
              val t = sdpObj.optString("type", if (fallbackAnswerIfLocalOffer) "answer" else "offer").lowercase()
              ParsedSignalingMessage.Sdp(t, sdpObj.optString("sdp"))
            } else if (nested.has("sdp")) {
              ParsedSignalingMessage.Sdp(if (fallbackAnswerIfLocalOffer) "answer" else "offer", nested.optString("sdp"))
            } else if (nested.has("candidate")) {
              val c = nested.optJSONObject("candidate") ?: nested
              val line = c.optString("candidate")
              if (line.isNotBlank()) {
                ParsedSignalingMessage.Candidate(
                  sdpMid = c.optString("sdpMid", "0"),
                  sdpMLineIndex = c.optInt("sdpMLineIndex", 0),
                  candidate = line,
                )
              } else {
                ParsedSignalingMessage.Unknown
              }
            } else {
              ParsedSignalingMessage.Unknown
            }
          }
        }
      }.getOrDefault(ParsedSignalingMessage.Unknown)
    }

    internal fun formatAuthHeader(rawAuth: String): String? {
      val trimmed = rawAuth.trim()
      if (trimmed.isEmpty()) return null
      if (trimmed.startsWith("Bearer ", true) || trimmed.startsWith("Basic ", true)) {
        return trimmed
      }
      if (trimmed.contains(':')) {
        return "Basic " + BcBase64.toBase64String(trimmed.toByteArray(Charsets.UTF_8))
      }
      return "Bearer $trimmed"
    }

    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private fun buildSignalingOkHttpClient(
      urlStr: String,
      allowSelfSignedLanTls: Boolean,
    ): OkHttpClient {
      val builder =
        OkHttpClient.Builder()
          .connectTimeout(8, TimeUnit.SECONDS)
          .readTimeout(15, TimeUnit.SECONDS)
          .writeTimeout(10, TimeUnit.SECONDS)
          .pingInterval(15, TimeUnit.SECONDS)

      val host = runCatching { URI(urlStr).host.orEmpty() }.getOrDefault("")
      if (allowSelfSignedLanTls && ApolloArtemisClient.isPrivateOrLanHost(host)) {
        val trustManager =
          object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
          }
        val sslCtx = SSLContext.getInstance("TLS").apply {
          init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }
        builder.sslSocketFactory(sslCtx.socketFactory, trustManager)
        builder.hostnameVerifier(HostnameVerifier { h, _ -> ApolloArtemisClient.isPrivateOrLanHost(h) || h.equals(host, ignoreCase = true) })
      }
      return builder.build()
    }
  }
}
