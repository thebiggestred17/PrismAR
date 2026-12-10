package com.example.ui.components

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.net.http.SslError
import android.view.MotionEvent
import android.view.View
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.example.apollo.ApolloArtemisClient
import com.example.model.AnchorMode
import com.example.model.ApolloAppEntry
import com.example.model.ApolloServerStatus
import com.example.model.ArtemisClientInfo
import com.example.model.OpticalMode
import com.example.model.SpatialPose
import com.example.model.SpatialStageMetrics
import com.example.model.SpatialWindow
import com.example.model.WindowKind
import com.example.model.WorkspaceSettings
import com.example.oracle.DetectiveScanAnalysis
import com.example.oracle.OracleChatMessage
import com.example.oracle.OracleUiState
import com.example.ui.theme.HudAmber
import com.example.ui.theme.HudPhosphorGreen
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.OpticalTeal
import com.example.ui.theme.OraclePrimaryContainer
import com.example.ui.theme.OracleSecondary
import com.example.ui.theme.PrismCardTranslucent
import com.example.ui.theme.PureBlackHud
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt

/** Holds primary WebView references so VR mode can mirror live browser/VNC views into the right eye. */
class SpatialWebViewRegistry {
  val webViews = mutableStateMapOf<String, WebView>()
}

data class WindowDragTargetBounds(
  val cardRectRoot: Rect = Rect.Zero,
  val grabBarRectRoot: Rect = Rect.Zero,
  val resizeHandleRectRoot: Rect = Rect.Zero,
)

@Composable
fun SpatialWindowCard(
  window: SpatialWindow,
  pose: SpatialPose,
  settings: WorkspaceSettings,
  viewportWidthPx: Float,
  viewportHeightPx: Float,
  eyeParallaxOffsetPx: Float,
  isMirrorEye: Boolean,
  webViewRegistry: SpatialWebViewRegistry,
  streamRegistry: SpatialStreamTextureRegistry,
  apolloStatus: ApolloServerStatus? = null,
  installedArtemis: ArtemisClientInfo? = null,
  allWindows: List<SpatialWindow> = emptyList(),
  oracleMessages: List<OracleChatMessage> = emptyList(),
  oracleUiState: OracleUiState = OracleUiState.Idle,
  briefingConfirmed: Boolean = false,
  isHandDragging: Boolean = false,
  isHandResizing: Boolean = false,
  onBoundsUpdated: (WindowDragTargetBounds) -> Unit = {},
  onBringToFront: () -> Unit,
  onDragDeltaDegrees: (Float, Float) -> Unit,
  onResizeCornerDeltaPx: (Float, Float) -> Unit = { _, _ -> },
  onCycleSize: () -> Unit,
  onToggleMinimize: () -> Unit,
  onToggleInteractionLock: () -> Unit,
  onPinAtGaze: () -> Unit,
  onReload: () -> Unit,
  onUpdateNote: (String) -> Unit,
  onRefreshApollo: () -> Unit = {},
  onPairApolloPrismAr: (String) -> Unit = {},
  onStartApolloStream: (ApolloAppEntry) -> Unit = {},
  onSubmitApolloPin: (String, String) -> Unit = { _, _ -> },
  onOpenApolloWebUi: () -> Unit = {},
  onLaunchArtemisApp: () -> Unit = {},
  onOpenTigerVncHost: () -> Unit = {},
  onConfirmBriefingSync: () -> Unit = {},
  onToggleStealthMode: () -> Unit = {},
  onOpenOracleWindow: (WindowKind, String?) -> Unit = { _, _ -> },
  onOpenVncLauncher: () -> Unit = {},
  onOpenVoiceHud: () -> Unit = {},
  onSendOracleMessage: (String, Bitmap?, String?, String?) -> Unit = { _, _, _, _ -> },
  onLogOracleCase: (DetectiveScanAnalysis) -> Unit = {},
  onClearOracleSession: () -> Unit = {},
  onClose: () -> Unit,
) {
  val density = LocalDensity.current
  val scaleFactor =
    if (settings.opticalMode == OpticalMode.VR) SpatialStageMetrics.VR_STAGE_SCALE
    else SpatialStageMetrics.AR_STAGE_SCALE
  val baseWidthDp = window.customWidthDp ?: window.sizePreset.widthDp
  val baseHeightDp = window.customHeightDp ?: window.sizePreset.heightDp
  val cardWidthDp = (baseWidthDp * scaleFactor).dp
  val cardHeightDp =
    if (window.isMinimized) (42f * scaleFactor.coerceAtLeast(0.75f)).dp
    else (baseHeightDp * scaleFactor).dp

  val cardWidthPx = with(density) { cardWidthDp.toPx() }
  val cardHeightPx = with(density) { cardHeightDp.toPx() }

  // Project 6DoF spatial anchor relative to current head/phone pose
  val trackingActive =
    settings.spatialTrackingEnabled && settings.anchorMode != AnchorMode.LOCKED
  val radToDeg = (180.0 / PI).toFloat()
  val baseDepth = window.depthMeters.coerceIn(0.6f, 3.0f)
  val effectiveDepth =
    if (trackingActive) (baseDepth - pose.tzMeters).coerceIn(0.45f, 3.2f)
    else baseDepth

  val transYawOffsetDeg =
    if (trackingActive) atan2(-pose.txMeters, effectiveDepth) * radToDeg else 0f
  val transPitchOffsetDeg =
    if (trackingActive) atan2(-pose.tyMeters, effectiveDepth) * radToDeg else 0f

  val relYawDeg =
    if (trackingActive) normalizeDeltaDeg(window.yawAnchorDeg - pose.yawDeg + transYawOffsetDeg)
    else window.yawAnchorDeg
  val relPitchDeg =
    if (trackingActive) (window.pitchAnchorDeg - pose.pitchDeg + transPitchOffsetDeg)
    else window.pitchAnchorDeg

  val depthScale =
    if (trackingActive) (baseDepth / effectiveDepth).coerceIn(0.70f, 1.50f)
    else 1f

  // Stereo IPD disparity scales inversely with depth for true 3D depth separation
  val stereoEyeOffsetPx = eyeParallaxOffsetPx * (1.45f / effectiveDepth)

  // Pixels per degree of field of view (wider zoomed-out virtual canvas without wide lens)
  val pxPerDegX = (viewportWidthPx / SpatialStageMetrics.FOV_H_DEG).coerceAtLeast(6f)
  val pxPerDegY = (viewportHeightPx / SpatialStageMetrics.FOV_V_DEG).coerceAtLeast(6f)

  val centerX = viewportWidthPx / 2f + relYawDeg * pxPerDegX + stereoEyeOffsetPx
  val centerY = viewportHeightPx / 2f - relPitchDeg * pxPerDegY

  val topLeftX = (centerX - cardWidthPx / 2f).roundToInt()
  val topLeftY = (centerY - cardHeightPx / 2f).roundToInt()

  val accentColor =
    when (window.kind) {
      WindowKind.VNC_BROWSER -> OpticalCyan
      WindowKind.WEB_BROWSER -> OpticalTeal
      WindowKind.APOLLO_ARTEMIS -> OpticalTeal
      WindowKind.APOLLO_STREAM -> OpticalTeal
      WindowKind.WEBRTC_STREAM -> OpticalCyan
      WindowKind.HUD_TELEMETRY -> HudAmber
      WindowKind.SPATIAL_NOTES -> HudPhosphorGreen
      WindowKind.ORACLE_BRIEFING -> OraclePrimaryContainer
      WindowKind.ORACLE_SCAN -> OracleSecondary
    }

  val isHudHighContrast =
    settings.opticalMode == OpticalMode.HUD && settings.hudHighContrastGlow
  val surfaceBg =
    if (isHudHighContrast && settings.hudBlackoutBackdrop) PureBlackHud.copy(alpha = 0.88f)
    else PrismCardTranslucent

  var latestCardRect by remember(window.id) { mutableStateOf(Rect.Zero) }
  var latestGrabRect by remember(window.id) { mutableStateOf(Rect.Zero) }
  var latestResizeRect by remember(window.id) { mutableStateOf(Rect.Zero) }
  val isHandInteracting = isHandDragging || isHandResizing

  Surface(
    modifier =
      Modifier
        .offset { IntOffset(topLeftX, topLeftY) }
        .zIndex(window.zIndex)
        .size(width = cardWidthDp, height = cardHeightDp)
        .graphicsLayer {
          cameraDistance = 18f * density.density
          scaleX = depthScale
          scaleY = depthScale
          rotationY = (-relYawDeg * 0.26f).coerceIn(-22f, 22f)
          rotationX = (relPitchDeg * 0.20f).coerceIn(-16f, 16f)
        }
        .then(
          if (!isMirrorEye) {
            Modifier.onGloballyPositioned { coords ->
              if (coords.isAttached) {
                latestCardRect = coords.boundsInRoot()
                onBoundsUpdated(
                  WindowDragTargetBounds(latestCardRect, latestGrabRect, latestResizeRect)
                )
              }
            }
          } else {
            Modifier
          }
        )
        .testTag("spatial_window_${window.id}"),
    shape = RoundedCornerShape(14.dp),
    color = surfaceBg,
    border =
      BorderStroke(
        width = if (isHandInteracting) 2.2.dp else if (isHudHighContrast) 1.5.dp else 1.dp,
        color =
          if (isHandInteracting) OpticalTeal
          else accentColor.copy(alpha = if (isHudHighContrast) 0.92f else 0.55f),
      ),
    shadowElevation = if (isHandInteracting) 16.dp else 10.dp,
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      // Draggable Spatial Window Title Bar
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(accentColor.copy(alpha = if (isHandDragging) 0.28f else 0.14f))
            .then(
              if (!isMirrorEye) {
                Modifier.pointerInput(window.id, pxPerDegX, pxPerDegY) {
                  detectDragGestures(
                    onDragStart = { onBringToFront() },
                    onDrag = { change, dragAmount ->
                      change.consume()
                      onDragDeltaDegrees(
                        dragAmount.x / pxPerDegX,
                        -dragAmount.y / pxPerDegY,
                      )
                    },
                  )
                }
              } else {
                Modifier
              }
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          modifier =
            Modifier
              .weight(1f)
              .fillMaxHeight()
              .then(
                if (!isMirrorEye) {
                  Modifier.onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                      latestGrabRect = coords.boundsInRoot()
                      onBoundsUpdated(
                        WindowDragTargetBounds(latestCardRect, latestGrabRect, latestResizeRect)
                      )
                    }
                  }
                } else {
                  Modifier
                }
              ),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Default.DragIndicator,
            contentDescription = "Drag window handle",
            tint = accentColor.copy(alpha = 0.72f),
            modifier = Modifier.size(15.dp),
          )
          Spacer(Modifier.width(3.dp))
          Icon(
            imageVector =
              when (window.kind) {
                WindowKind.VNC_BROWSER -> Icons.Default.Computer
                WindowKind.WEB_BROWSER -> Icons.Default.Language
                WindowKind.APOLLO_ARTEMIS -> Icons.Default.Gamepad
                WindowKind.APOLLO_STREAM -> Icons.Default.LiveTv
                WindowKind.WEBRTC_STREAM -> Icons.Default.Router
                WindowKind.HUD_TELEMETRY -> Icons.Default.Speed
                WindowKind.SPATIAL_NOTES -> Icons.Default.EditNote
                WindowKind.ORACLE_BRIEFING -> Icons.Default.Dashboard
                WindowKind.ORACLE_SCAN -> Icons.Default.Psychology
              },
            contentDescription = window.title,
            tint = accentColor,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text = window.title,
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
        }

        if (!isMirrorEye && settings.opticalMode != OpticalMode.VR) {
          if (window.kind == WindowKind.VNC_BROWSER ||
            window.kind == WindowKind.WEB_BROWSER ||
            window.kind == WindowKind.APOLLO_STREAM ||
            window.kind == WindowKind.WEBRTC_STREAM
          ) {
            SmallWindowIconButton(
              icon = if (window.interactionLockedToContent) Icons.Default.LockOpen else Icons.Default.Lock,
              tint = if (window.interactionLockedToContent) OpticalTeal else HudAmber,
              description = "Toggle content mouse & keyboard interaction",
              testTag = "win_interact_${window.id}",
              onClick = onToggleInteractionLock,
            )
            SmallWindowIconButton(
              icon = Icons.Default.Refresh,
              tint = TextSecondary,
              description = "Reload stream or page",
              testTag = "win_reload_${window.id}",
              onClick = onReload,
            )
          }
          SmallWindowIconButton(
            icon = Icons.Default.PushPin,
            tint = TextSecondary,
            description = "Pin to center of gaze",
            testTag = "win_pin_${window.id}",
            onClick = onPinAtGaze,
          )
          SmallWindowIconButton(
            icon = Icons.Default.AspectRatio,
            tint = TextSecondary,
            description = "Cycle window size",
            testTag = "win_size_${window.id}",
            onClick = onCycleSize,
          )
          SmallWindowIconButton(
            icon = if (window.isMinimized) Icons.Default.OpenInFull else Icons.Default.Minimize,
            tint = TextSecondary,
            description = "Minimize or expand window",
            testTag = "win_min_${window.id}",
            onClick = onToggleMinimize,
          )
          SmallWindowIconButton(
            icon = Icons.Default.Close,
            tint = SignalCoral,
            description = "Close window",
            testTag = "win_close_${window.id}",
            onClick = onClose,
          )
        }
      }

      if (!window.isMinimized) {
        val bodyDragEnabled =
          !isMirrorEye && (!window.interactionLockedToContent || window.kind == WindowKind.HUD_TELEMETRY)
        Box(
          modifier =
            Modifier
              .weight(1f)
              .fillMaxWidth()
              .then(
                if (bodyDragEnabled) {
                  Modifier.pointerInput(window.id, pxPerDegX, pxPerDegY) {
                    detectDragGestures(
                      onDragStart = { onBringToFront() },
                      onDrag = { change, dragAmount ->
                        change.consume()
                        onDragDeltaDegrees(
                          dragAmount.x / pxPerDegX,
                          -dragAmount.y / pxPerDegY,
                        )
                      },
                    )
                  }
                } else {
                  Modifier
                }
              )
        ) {
          when (window.kind) {
            WindowKind.VNC_BROWSER,
            WindowKind.WEB_BROWSER -> {
              if (isMirrorEye) {
                MirroredWebContentView(sourceWebView = webViewRegistry.webViews[window.id])
              } else {
                SpatialBrowserWebView(
                  windowId = window.id,
                  url = window.browserUrl,
                  reloadNonce = window.reloadNonce,
                  interactive = window.interactionLockedToContent,
                  allowSelfSignedLanSsl = window.allowSelfSignedLanSsl,
                  trustedLanHost = window.vncHost,
                  httpAuthUser = window.vncUsername,
                  httpAuthPass = window.vncPassword,
                  registry = webViewRegistry,
                )
              }
            }
            WindowKind.APOLLO_ARTEMIS -> {
              ApolloArtemisWindowContent(
                window = window,
                status = apolloStatus,
                installedArtemis = installedArtemis,
                compact = settings.opticalMode == OpticalMode.VR,
                readOnly = isMirrorEye,
                onRefresh = onRefreshApollo,
                onPairPrismAr = onPairApolloPrismAr,
                onStartStreamApp = onStartApolloStream,
                onSubmitPin = onSubmitApolloPin,
                onOpenWebUi = onOpenApolloWebUi,
                onLaunchArtemis = onLaunchArtemisApp,
                onOpenTigerVnc = onOpenTigerVncHost,
              )
            }
            WindowKind.APOLLO_STREAM -> {
              ApolloStreamWindowContent(
                window = window,
                compact = settings.opticalMode == OpticalMode.VR,
                isMirrorEye = isMirrorEye,
                streamRegistry = streamRegistry,
                onPairHostRequest = { onPairApolloPrismAr("PrismAR") },
              )
            }
            WindowKind.WEBRTC_STREAM -> {
              WebRtcStreamWindowContent(
                window = window,
                compact = settings.opticalMode == OpticalMode.VR,
                isMirrorEye = isMirrorEye,
                streamRegistry = streamRegistry,
              )
            }
            WindowKind.HUD_TELEMETRY -> {
              HudTelemetryContent(
                pose = pose,
                settings = settings,
                compact = settings.opticalMode == OpticalMode.VR,
              )
            }
            WindowKind.SPATIAL_NOTES -> {
              SpatialNotesContent(
                text = window.noteText,
                onTextChange = onUpdateNote,
                readOnly = isMirrorEye,
              )
            }
            WindowKind.ORACLE_BRIEFING -> {
              OracleBriefingWindowContent(
                pose = pose,
                settings = settings,
                windows = allWindows,
                briefingConfirmed = briefingConfirmed,
                compact = settings.opticalMode == OpticalMode.VR,
                readOnly = isMirrorEye,
                onConfirmSync = onConfirmBriefingSync,
                onToggleStealth = onToggleStealthMode,
                onOpenDetectiveScan = { onOpenOracleWindow(WindowKind.ORACLE_SCAN, null) },
                onOpenLauncher = onOpenVncLauncher,
                onOpenVoiceHud = onOpenVoiceHud,
                onSubmitPrompt = { prompt -> onOpenOracleWindow(WindowKind.ORACLE_SCAN, prompt) },
              )
            }
            WindowKind.ORACLE_SCAN -> {
              OracleScanWindowContent(
                messages = oracleMessages,
                uiState = oracleUiState,
                readOnly = isMirrorEye,
                onSendMessage = onSendOracleMessage,
                onLogCase = onLogOracleCase,
                onClearSession = onClearOracleSession,
                onOpenBriefing = { onOpenOracleWindow(WindowKind.ORACLE_BRIEFING, null) },
                onOpenVoiceHud = onOpenVoiceHud,
              )
            }
          }

          if (!isMirrorEye) {
            Box(
              modifier =
                Modifier
                  .align(Alignment.BottomEnd)
                  .size(36.dp)
                  .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                      latestResizeRect = coords.boundsInRoot()
                      onBoundsUpdated(
                        WindowDragTargetBounds(latestCardRect, latestGrabRect, latestResizeRect)
                      )
                    }
                  }
                  .pointerInput(window.id, depthScale) {
                    detectDragGestures(
                      onDragStart = { onBringToFront() },
                      onDrag = { change, dragAmount ->
                        change.consume()
                        onResizeCornerDeltaPx(dragAmount.x * depthScale, dragAmount.y * depthScale)
                      },
                    )
                  }
                  .testTag("win_resize_${window.id}")
            ) {
              Canvas(modifier = Modifier.fillMaxSize().padding(5.dp)) {
                val gripColor =
                  if (isHandResizing) OpticalTeal else accentColor.copy(alpha = 0.85f)
                val strokePx = (if (isHandResizing) 3.dp else 2.dp).toPx()
                val path =
                  Path().apply {
                    moveTo(size.width * 0.25f, size.height)
                    lineTo(size.width, size.height)
                    lineTo(size.width, size.height * 0.25f)
                  }
                drawPath(
                  path = path,
                  color = gripColor,
                  style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
                drawLine(
                  color = gripColor.copy(alpha = 0.72f),
                  start = Offset(size.width * 0.45f, size.height * 0.80f),
                  end = Offset(size.width * 0.80f, size.height * 0.45f),
                  strokeWidth = strokePx * 0.75f,
                  cap = StrokeCap.Round,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SmallWindowIconButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  tint: Color,
  description: String,
  testTag: String,
  onClick: () -> Unit,
) {
  IconButton(
    onClick = onClick,
    modifier = Modifier.size(28.dp).testTag(testTag),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = description,
      tint = tint,
      modifier = Modifier.size(15.dp),
    )
  }
}

@SuppressLint("SetJavaScriptEnabled", "WebViewClientOnReceivedSslError")
@Composable
private fun SpatialBrowserWebView(
  windowId: String,
  url: String,
  reloadNonce: Int,
  interactive: Boolean,
  allowSelfSignedLanSsl: Boolean,
  trustedLanHost: String,
  httpAuthUser: String,
  httpAuthPass: String,
  registry: SpatialWebViewRegistry,
) {
  val webViewRef = remember { mutableStateMapOf<String, WebView>() }
  var lastLoadedUrl by remember(windowId) { mutableStateOf(url) }
  var lastReloadNonce by remember(windowId) { mutableIntStateOf(reloadNonce) }
  var prevInteractive by remember(windowId) { mutableStateOf(interactive) }

  Box(modifier = Modifier.fillMaxSize().background(ObsidianVoid)) {
    AndroidView(
      factory = { context ->
        WebView(context).apply {
          setBackgroundColor(android.graphics.Color.parseColor("#050811"))
          setLayerType(View.LAYER_TYPE_HARDWARE, null)
          isFocusable = true
          isFocusableInTouchMode = true
          setOnTouchListener { v, event ->
            if (interactive && event.actionMasked == MotionEvent.ACTION_DOWN) {
              v.requestFocus()
            }
            false
          }
          setOnGenericMotionListener { v, event ->
            if (interactive && event.actionMasked == MotionEvent.ACTION_HOVER_ENTER) {
              v.requestFocus()
            }
            false
          }
          settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = true
            allowFileAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            allowContentAccess = true
          }
          webViewClient =
            object : WebViewClient() {
              override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?,
              ) {
                val errHost = runCatching { java.net.URI(error?.url.orEmpty()).host.orEmpty() }.getOrDefault("")
                val isScopedLanHost =
                  allowSelfSignedLanSsl &&
                    ((trustedLanHost.isNotBlank() && errHost.equals(trustedLanHost, ignoreCase = true)) ||
                      ApolloArtemisClient.isPrivateOrLanHost(errHost))
                if (isScopedLanHost) {
                  handler?.proceed()
                } else {
                  handler?.cancel()
                }
              }

              override fun onReceivedHttpAuthRequest(
                view: WebView?,
                handler: HttpAuthHandler?,
                host: String?,
                realm: String?,
              ) {
                if (httpAuthUser.isNotBlank() && httpAuthPass.isNotBlank()) {
                  handler?.proceed(httpAuthUser, httpAuthPass)
                } else {
                  super.onReceivedHttpAuthRequest(view, handler, host, realm)
                }
              }
            }
          webChromeClient =
            object : WebChromeClient() {
              override fun onPermissionRequest(request: PermissionRequest?) {
                request ?: return
                val allowed = mutableListOf<String>()
                for (res in request.resources) {
                  when (res) {
                    PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> allowed.add(res)
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> {
                      if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                      ) {
                        allowed.add(res)
                      }
                    }
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> {
                      if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                      ) {
                        allowed.add(res)
                      }
                    }
                  }
                }
                if (allowed.isNotEmpty()) {
                  request.grant(allowed.toTypedArray())
                } else {
                  request.deny()
                }
              }
            }
          loadUrl(url)
          registry.webViews[windowId] = this
          webViewRef[windowId] = this
        }
      },
      update = { view ->
        if (view.isEnabled != interactive) {
          view.isEnabled = interactive
          view.isFocusable = interactive
          view.isFocusableInTouchMode = interactive
        }
        if (interactive && !prevInteractive) {
          view.requestFocus()
        }
        prevInteractive = interactive
      },
      modifier = Modifier.fillMaxSize(),
    )

    LaunchedEffect(url, reloadNonce) {
      val wv = webViewRef[windowId]
      if (wv != null && (url != lastLoadedUrl || reloadNonce != lastReloadNonce)) {
        lastLoadedUrl = url
        lastReloadNonce = reloadNonce
        wv.loadUrl(url)
      }
    }

    DisposableEffect(windowId) {
      onDispose {
        registry.webViews.remove(windowId)?.destroy()
        webViewRef.remove(windowId)
      }
    }

    if (!interactive) {
      // Shield overlay when touch interaction is locked off so dragging/viewing is effortless
      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.20f))
      )
    }
  }
}

@Composable
private fun MirroredWebContentView(sourceWebView: WebView?) {
  var mirrorRef by remember { mutableStateOf<WebMirrorCanvasView?>(null) }

  AndroidView(
    factory = { ctx -> WebMirrorCanvasView(ctx).also { mirrorRef = it } },
    modifier = Modifier.fillMaxSize().background(ObsidianVoid),
  )

  LaunchedEffect(sourceWebView, mirrorRef) {
    val target = mirrorRef ?: return@LaunchedEffect
    while (isActive) {
      target.sourceView = sourceWebView
      target.invalidate()
      delay(40L)
    }
  }
}

private class WebMirrorCanvasView(context: Context) : View(context) {
  var sourceView: WebView? = null

  override fun onDraw(canvas: AndroidCanvas) {
    super.onDraw(canvas)
    val src = sourceView ?: return
    if (src.width <= 0 || src.height <= 0) return
    val sx = width.toFloat() / src.width.toFloat()
    val sy = height.toFloat() / src.height.toFloat()
    canvas.save()
    canvas.scale(sx, sy)
    runCatching { src.draw(canvas) }
    canvas.restore()
  }
}

@Composable
private fun HudTelemetryContent(
  pose: SpatialPose,
  settings: WorkspaceSettings,
  compact: Boolean,
) {
  var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(Unit) {
    while (isActive) {
      nowMillis = System.currentTimeMillis()
      delay(500L)
    }
  }

  val timeText = remember(nowMillis) {
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(nowMillis))
  }
  val dateText = remember(nowMillis) {
    SimpleDateFormat("EEE • MMM d", Locale.getDefault()).format(Date(nowMillis)).uppercase()
  }

  val axisStatus =
    when {
      settings.flipXAxis && settings.flipYAxis -> "MIRROR X+Y"
      settings.flipXAxis -> "MIRROR X-AXIS"
      settings.flipYAxis -> "MIRROR Y-AXIS"
      else -> "DIRECT OPTICS"
    }

  Row(
    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = timeText,
        style =
          TextStyle(
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = if (compact) 18.sp else 26.sp,
            color = OpticalCyan,
          ),
      )
      Text(
        text = dateText,
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
      )
      Spacer(Modifier.height(8.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier =
            Modifier
              .size(7.dp)
              .clip(CircleShape)
              .background(if (pose.hasSensor) HudPhosphorGreen else HudAmber)
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text = "${settings.opticalMode.label} • $axisStatus",
          style = MaterialTheme.typography.labelSmall,
          color = HudAmber,
        )
      }
      Spacer(Modifier.height(4.dp))
      Text(
        text =
          String.format(
            Locale.US,
            "YAW %+.0f°  PIT %+.0f°",
            pose.yawDeg,
            pose.pitchDeg,
          ),
        style = MaterialTheme.typography.labelMedium,
        color = OpticalTeal,
      )
      Text(
        text =
          String.format(
            Locale.US,
            "%s  X%+.2f Y%+.2f Z%+.2fm",
            if (pose.has6DofAccel) "6DoF" else "3DoF",
            pose.txMeters,
            pose.tyMeters,
            pose.tzMeters,
          ),
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
      )
    }

    // Artificial Horizon Indicator
    Canvas(modifier = Modifier.size(if (compact) 56.dp else 78.dp)) {
      val radius = size.minDimension / 2f - 4f
      val center = Offset(size.width / 2f, size.height / 2f)

      drawCircle(
        color = OpticalCyan.copy(alpha = 0.45f),
        radius = radius,
        center = center,
        style = Stroke(width = 2f),
      )

      rotate(degrees = -pose.rollDeg.coerceIn(-60f, 60f), pivot = center) {
        val pitchOff = (pose.pitchDeg / 45f).coerceIn(-0.7f, 0.7f) * radius
        drawLine(
          color = OpticalTeal,
          start = Offset(center.x - radius * 0.75f, center.y + pitchOff),
          end = Offset(center.x + radius * 0.75f, center.y + pitchOff),
          strokeWidth = 2.5f,
        )
        drawLine(
          color = OpticalCyan.copy(alpha = 0.45f),
          start = Offset(center.x - radius * 0.4f, center.y + pitchOff - 12f),
          end = Offset(center.x + radius * 0.4f, center.y + pitchOff - 12f),
          strokeWidth = 1.5f,
        )
      }

      // Fixed center aircraft/gaze reference chevron
      drawLine(
        color = HudAmber,
        start = Offset(center.x - 10f, center.y),
        end = Offset(center.x + 10f, center.y),
        strokeWidth = 2.5f,
      )
      drawCircle(color = HudAmber, radius = 3f, center = center)
    }
  }
}

@Composable
private fun SpatialNotesContent(
  text: String,
  onTextChange: (String) -> Unit,
  readOnly: Boolean,
) {
  Box(
    modifier =
      Modifier
        .fillMaxSize()
        .padding(10.dp)
        .clip(RoundedCornerShape(8.dp))
        .background(Color(0x660B111E))
        .border(1.dp, Color(0x3334D399), RoundedCornerShape(8.dp))
        .padding(10.dp)
  ) {
    if (readOnly) {
      Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
      )
    } else {
      BasicTextField(
        value = text,
        onValueChange = onTextChange,
        textStyle =
          MaterialTheme.typography.bodySmall.copy(
            color = TextPrimary,
            fontFamily = JetBrainsMonoFamily,
          ),
        cursorBrush = SolidColor(HudPhosphorGreen),
        modifier = Modifier.fillMaxSize(),
      )
    }
  }
}

private fun normalizeDeltaDeg(deg: Float): Float {
  var d = deg % 360f
  if (d > 180f) d -= 360f
  if (d < -180f) d += 360f
  return d
}
