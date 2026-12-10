package com.example.model

enum class OpticalMode(val label: String) {
  NORMAL("AR"),
  HUD("HUD"),
  VR("VR"),
}

enum class AnchorMode(val label: String) {
  WORLD("World Anchor"),
  FOLLOW("Soft Follow"),
  LOCKED("Screen Lock"),
}

enum class OrientationLockMode(val label: String) {
  AUTO_ROTATE("Auto"),
  LOCKED("Locked"),
  LANDSCAPE("Landscape"),
  PORTRAIT("Portrait"),
}

enum class WindowKind {
  VNC_BROWSER,
  WEB_BROWSER,
  APOLLO_ARTEMIS,
  APOLLO_STREAM,
  WEBRTC_STREAM,
  HUD_TELEMETRY,
  SPATIAL_NOTES,
  ORACLE_BRIEFING,
  ORACLE_SCAN,
}

enum class VncConnectionMode {
  DIRECT_RFB,
  WEB_NOVNC_URL,
  LOCAL_DEMO_RFB,
  APOLLO_ARTEMIS,
  WEBRTC_STREAM,
}

enum class WebRtcSignalingMode(val label: String) {
  WEBSOCKET("WebSocket"),
  WHEP_HTTP("WHEP HTTP"),
  MANUAL_SDP("Manual SDP"),
}

enum class WindowSizePreset(val widthDp: Float, val heightDp: Float, val tag: String) {
  COMPACT(260f, 195f, "S"),
  MEDIUM(330f, 245f, "M"),
  LARGE(410f, 300f, "L"),
}

enum class XrHandGesture(val label: String) {
  NONE("NO HAND"),
  HOVER("READY"),
  PINCH_CLICK("PINCH"),
  PINCH_HOLD("DRAG"),
  MIDDLE_PINCH("ALT PINCH"),
  FIST_GRAB("GRAB"),
  OPEN_PALM("PALM MENU"),
}

data class HandPoint(
  val x: Float,
  val y: Float,
  val z: Float = 0f,
)

data class XrHandState(
  val isTracked: Boolean = false,
  val modelReady: Boolean = false,
  val errorMessage: String? = null,
  val handedness: String = "Right",
  val landmarks: List<HandPoint> = emptyList(),
  val thumbTip: HandPoint = HandPoint(0.5f, 0.5f),
  val indexTip: HandPoint = HandPoint(0.5f, 0.5f),
  val cursorNorm: HandPoint = HandPoint(0.5f, 0.5f),
  val pinchProgress: Float = 0f,
  val palmDwellProgress: Float = 0f,
  val gesture: XrHandGesture = XrHandGesture.NONE,
  val isPinching: Boolean = false,
  val clickPulseTick: Int = 0,
  val isSimulated: Boolean = false,
)

data class SpatialPose(
  val yawDeg: Float = 0f,
  val pitchDeg: Float = 0f,
  val rollDeg: Float = 0f,
  val txMeters: Float = 0f,
  val tyMeters: Float = 0f,
  val tzMeters: Float = 0f,
  val hasSensor: Boolean = false,
  val has6DofAccel: Boolean = false,
)

data class ApolloAppEntry(
  val id: Int,
  val title: String,
  val isHdrSupported: Boolean = false,
)

data class ApolloServerStatus(
  val host: String,
  val isChecking: Boolean = false,
  val isPairing: Boolean = false,
  val online: Boolean = false,
  val hostname: String = "",
  val pairStatus: Boolean? = null,
  val currentGameId: Int = 0,
  val stateText: String = "",
  val httpsPort: Int = 47984,
  val webPort: Int = 47990,
  val appNames: List<String> = emptyList(),
  val appEntries: List<ApolloAppEntry> = emptyList(),
  val errorMessage: String? = null,
  val lastPinMessage: String? = null,
  val pairingPinPrompt: String? = null,
)

data class ArtemisClientInfo(
  val packageName: String,
  val appLabel: String,
  val isArtemisFork: Boolean,
)

data class VncProfile(
  val id: String,
  val label: String,
  val mode: VncConnectionMode,
  val host: String = "",
  val port: Int = 5900,
  val webUrl: String = "",
  val username: String = "",
  val apolloWebPort: Int = 47990,
  val webrtcSignalingMode: WebRtcSignalingMode = WebRtcSignalingMode.WEBSOCKET,
  val webrtcStunUrl: String = "stun:stun.l.google.com:19302",
  val webrtcTurnUrl: String = "",
  val webrtcTurnUser: String = "",
  val webrtcTurnPass: String = "",
  val webrtcCodec: String = "H264",
  val webrtcForceRelay: Boolean = false,
  val webrtcCreateOffer: Boolean = true,
)

data class SpatialWindow(
  val id: String,
  val title: String,
  val kind: WindowKind,
  val yawAnchorDeg: Float = 0f,
  val pitchAnchorDeg: Float = 0f,
  val depthMeters: Float = 1.45f,
  val sizePreset: WindowSizePreset = WindowSizePreset.MEDIUM,
  val isMinimized: Boolean = false,
  val zIndex: Float = 1f,
  val interactionLockedToContent: Boolean = true,
  val browserUrl: String = "",
  val vncMode: VncConnectionMode = VncConnectionMode.WEB_NOVNC_URL,
  val vncHost: String = "",
  val vncPort: Int = 5900,
  val vncUsername: String = "",
  val vncPassword: String = "",
  val apolloHttpPort: Int = 47989,
  val apolloWebPort: Int = 47990,
  val apolloHttpsPort: Int = 47984,
  val apolloAppId: Int = 0,
  val apolloAppTitle: String = "",
  val apolloStreamWidth: Int = 1280,
  val apolloStreamHeight: Int = 720,
  val apolloStreamFps: Int = 60,
  val webrtcSignalingMode: WebRtcSignalingMode = WebRtcSignalingMode.WEBSOCKET,
  val webrtcStunUrl: String = "stun:stun.l.google.com:19302",
  val webrtcTurnUrl: String = "",
  val webrtcTurnUser: String = "",
  val webrtcTurnPass: String = "",
  val webrtcAuthToken: String = "",
  val webrtcCodec: String = "H264",
  val webrtcForceRelay: Boolean = false,
  val webrtcCreateOffer: Boolean = true,
  val customWidthDp: Float? = null,
  val customHeightDp: Float? = null,
  val allowSelfSignedLanSsl: Boolean = false,
  val noteText: String = "Pinned in spatial workspace.\nDrag header bar to anchor in 3D space.",
  val reloadNonce: Int = 0,
)

object SpatialStageMetrics {
  const val FOV_H_DEG = 64f
  const val FOV_V_DEG = 86f
  const val AR_STAGE_SCALE = 0.86f
  const val VR_STAGE_SCALE = 0.50f
  const val MIN_WINDOW_WIDTH_DP = 190f
  const val MAX_WINDOW_WIDTH_DP = 760f
  const val MIN_WINDOW_HEIGHT_DP = 140f
  const val MAX_WINDOW_HEIGHT_DP = 560f
}

data class WorkspaceSettings(
  val opticalMode: OpticalMode = OpticalMode.NORMAL,
  val flipXAxis: Boolean = false,
  val flipYAxis: Boolean = false,
  val hudBlackoutBackdrop: Boolean = true,
  val hudHighContrastGlow: Boolean = true,
  val spatialTrackingEnabled: Boolean = true,
  val anchorMode: AnchorMode = AnchorMode.WORLD,
  val orientationLockMode: OrientationLockMode = OrientationLockMode.AUTO_ROTATE,
  val cameraPassthroughEnabled: Boolean = true,
  val vrIpdOffsetDp: Float = 14f,
  val vrViewportPaddingDp: Float = 8f,
  val handTrackingEnabled: Boolean = true,
  val showHandSkeleton: Boolean = true,
  val hudFrontCameraHands: Boolean = true,
  val stealthModeEnabled: Boolean = false,
)
