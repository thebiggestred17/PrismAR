package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageProxy
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.ScreenLockRotation
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.hand.XrGestureEvent
import com.example.hand.XrHandTracker
import com.example.hand.XrTouchDispatcher
import com.example.model.AnchorMode
import com.example.model.ApolloServerStatus
import com.example.model.ArtemisClientInfo
import com.example.model.OpticalMode
import com.example.model.OrientationLockMode
import com.example.model.SpatialPose
import com.example.model.SpatialWindow
import com.example.model.WindowKind
import com.example.model.WorkspaceSettings
import com.example.model.XrHandGesture
import com.example.model.XrHandState
import com.example.oracle.OracleChatMessage
import com.example.oracle.OracleUiState
import com.example.ui.components.CameraMirrorEyeView
import com.example.ui.components.CameraPassthroughLayer
import com.example.ui.components.OpticsControlSheet
import com.example.ui.components.SpatialHorizonReticle
import com.example.ui.components.SpatialStreamTextureRegistry
import com.example.ui.components.SpatialWebViewRegistry
import com.example.ui.components.SpatialWindowCard
import com.example.ui.components.VncLauncherSheet
import com.example.ui.components.VoiceCommandOverlay
import com.example.ui.components.VrCameraFrameRelay
import com.example.ui.components.WindowDragTargetBounds
import com.example.ui.components.XrCursorLabelOverlay
import com.example.ui.components.XrHandOverlayCanvas
import com.example.ui.components.XrHandSimulatorPad
import com.example.ui.components.XrQuickGestureMenu
import com.example.ui.theme.DeepSpaceSurface
import com.example.ui.theme.ElevatedGlassSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.HudAmber
import com.example.ui.theme.HudPhosphorGreen
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.OpticalTeal
import com.example.ui.theme.OraclePrimary
import com.example.ui.theme.OracleSecondary
import com.example.ui.theme.PureBlackHud
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.SpatialWorkspaceViewModel
import kotlinx.coroutines.delay
import kotlin.math.abs

@Composable
fun SpatialWorkspaceScreen(
  viewModel: SpatialWorkspaceViewModel = viewModel(),
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val rootView = LocalView.current.rootView

  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val pose by viewModel.pose.collectAsStateWithLifecycle()
  val windows by viewModel.windows.collectAsStateWithLifecycle()
  val savedProfiles by viewModel.savedProfiles.collectAsStateWithLifecycle()
  val handState by viewModel.handState.collectAsStateWithLifecycle()
  val apolloStatuses by viewModel.apolloStatuses.collectAsStateWithLifecycle()
  val installedArtemis by viewModel.installedArtemis.collectAsStateWithLifecycle()
  val oracleMessages by viewModel.oracleMessages.collectAsStateWithLifecycle()
  val oracleUiState by viewModel.oracleUiState.collectAsStateWithLifecycle()
  val voiceDirectives by viewModel.voiceDirectives.collectAsStateWithLifecycle()
  val voiceTranscript by viewModel.voiceTranscript.collectAsStateWithLifecycle()
  val briefingConfirmed by viewModel.briefingConfirmed.collectAsStateWithLifecycle()

  var hasCameraPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    )
  }
  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasCameraPermission = granted
    }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> {
          hasCameraPermission =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
              PackageManager.PERMISSION_GRANTED
          viewModel.refreshArtemisInstallation()
          viewModel.onResumeTracking()
        }
        Lifecycle.Event.ON_PAUSE -> viewModel.onPauseTracking()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  var showVncSheet by remember { mutableStateOf(false) }
  var showOpticsSheet by remember { mutableStateOf(false) }
  var showXrQuickMenu by remember { mutableStateOf(false) }
  var showHandSimPad by remember { mutableStateOf(false) }
  var showVoiceOverlay by remember { mutableStateOf(false) }
  var chromeVisible by remember { mutableStateOf(true) }
  var gestureToast by remember { mutableStateOf<String?>(null) }

  val webViewRegistry = remember { SpatialWebViewRegistry() }
  val streamRegistry = remember { SpatialStreamTextureRegistry() }
  var leftEyePreviewView by remember { mutableStateOf<PreviewView?>(null) }
  var activeViewportCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
  var activeViewportAspect by remember { mutableFloatStateOf(9f / 16f) }

  val touchDispatcher = remember { XrTouchDispatcher() }
  val activity = remember(context) { context.findActivity() }
  val windowBoundsMap = remember { mutableStateMapOf<String, WindowDragTargetBounds>() }
  var activePinchDragWindowId by remember { mutableStateOf<String?>(null) }
  var activePinchResizeWindowId by remember { mutableStateOf<String?>(null) }
  val currentWindows by rememberUpdatedState(windows)
  val currentSettings by rememberUpdatedState(settings)
  val densityPx = LocalDensity.current.density
  val currentDensity by rememberUpdatedState(densityPx)

  LaunchedEffect(windows) {
    val activeIds = windows.map { it.id }.toSet()
    windowBoundsMap.keys.retainAll(activeIds)
    if (activePinchDragWindowId != null && activePinchDragWindowId !in activeIds) {
      activePinchDragWindowId = null
    }
    if (activePinchResizeWindowId != null && activePinchResizeWindowId !in activeIds) {
      activePinchResizeWindowId = null
    }
  }

  // Apply Auto-Rotate (default) or Orientation Lock
  LaunchedEffect(activity, settings.orientationLockMode) {
    activity?.requestedOrientation =
      when (settings.orientationLockMode) {
        OrientationLockMode.AUTO_ROTATE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        OrientationLockMode.LOCKED -> ActivityInfo.SCREEN_ORIENTATION_LOCKED
        OrientationLockMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        OrientationLockMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
      }
  }

  // Clear transient gesture banner after 1.8s
  LaunchedEffect(gestureToast) {
    if (gestureToast != null) {
      delay(1800L)
      gestureToast = null
    }
  }

  // Dispatch direct XR pinch-to-resize/drag on window frames, real MotionEvents on controls, and XR gestures
  LaunchedEffect(viewModel, rootView) {
    var lastPinchDragNorm = Offset.Zero
    viewModel.handEvents.collect { event ->
      val coords = activeViewportCoords
      fun mapNormToRoot(nx: Float, ny: Float): Offset {
        if (coords == null || !coords.isAttached) {
          val w = rootView.width.toFloat().coerceAtLeast(1f)
          val h = rootView.height.toFloat().coerceAtLeast(1f)
          return Offset(nx * w, ny * h)
        }
        val size = coords.size
        val localPt = Offset(nx * size.width.toFloat(), ny * size.height.toFloat())
        return coords.localToRoot(localPt)
      }

      when (event) {
        is XrGestureEvent.PointerDown -> {
          val rootPt = mapNormToRoot(event.normX, event.normY)
          val hitResizeWin =
            currentWindows
              .sortedByDescending { it.zIndex }
              .firstOrNull { win ->
                if (win.isMinimized) return@firstOrNull false
                val bounds = windowBoundsMap[win.id] ?: return@firstOrNull false
                !bounds.resizeHandleRectRoot.isEmpty &&
                  bounds.resizeHandleRectRoot.inflate(14f).contains(rootPt)
              }

          if (hitResizeWin != null) {
            activePinchResizeWindowId = hitResizeWin.id
            activePinchDragWindowId = null
            lastPinchDragNorm = Offset(event.normX, event.normY)
            viewModel.bringToFront(hitResizeWin.id)
          } else {
            val hitDragWin =
              currentWindows
                .sortedByDescending { it.zIndex }
                .firstOrNull { win ->
                  val bounds = windowBoundsMap[win.id] ?: return@firstOrNull false
                  val inGrabBar =
                    !bounds.grabBarRectRoot.isEmpty && bounds.grabBarRectRoot.contains(rootPt)
                  val inActionButtonsZone =
                    !bounds.grabBarRectRoot.isEmpty &&
                      !inGrabBar &&
                      rootPt.y in bounds.grabBarRectRoot.top..bounds.grabBarRectRoot.bottom
                  val inCardBody =
                    !bounds.cardRectRoot.isEmpty &&
                      bounds.cardRectRoot.contains(rootPt) &&
                      !inActionButtonsZone
                  val bodyDraggable =
                    !win.interactionLockedToContent ||
                      win.kind == WindowKind.HUD_TELEMETRY ||
                      currentSettings.opticalMode == OpticalMode.VR
                  inGrabBar || (inCardBody && bodyDraggable)
                }

            if (hitDragWin != null) {
              activePinchResizeWindowId = null
              activePinchDragWindowId = hitDragWin.id
              lastPinchDragNorm = Offset(event.normX, event.normY)
              viewModel.bringToFront(hitDragWin.id)
            } else {
              activePinchResizeWindowId = null
              activePinchDragWindowId = null
              touchDispatcher.dispatchPointerDown(rootView, rootPt.x, rootPt.y)
            }
          }
        }
        is XrGestureEvent.PointerMove -> {
          val resizeId = activePinchResizeWindowId
          val dragId = activePinchDragWindowId
          if (resizeId != null) {
            val dx = event.normX - lastPinchDragNorm.x
            val dy = event.normY - lastPinchDragNorm.y
            lastPinchDragNorm = Offset(event.normX, event.normY)
            val vpW = (coords?.size?.width ?: rootView.width).toFloat().coerceAtLeast(1f)
            val vpH = (coords?.size?.height ?: rootView.height).toFloat().coerceAtLeast(1f)
            viewModel.resizeWindowFromCornerPx(
              windowId = resizeId,
              deltaPxX = dx * vpW,
              deltaPxY = dy * vpH,
              viewportWidthPx = vpW,
              viewportHeightPx = vpH,
              density = currentDensity,
            )
          } else if (dragId != null) {
            val dx = event.normX - lastPinchDragNorm.x
            val dy = event.normY - lastPinchDragNorm.y
            lastPinchDragNorm = Offset(event.normX, event.normY)
            val (dYaw, dPitch) = XrHandTracker.normDeltaToAnchorDeg(dx, dy)
            viewModel.moveWindowAnchor(dragId, dYaw, dPitch)
          } else {
            val pt = mapNormToRoot(event.normX, event.normY)
            touchDispatcher.dispatchPointerMove(rootView, pt.x, pt.y)
          }
        }
        is XrGestureEvent.PointerUp -> {
          if (activePinchResizeWindowId != null || activePinchDragWindowId != null) {
            activePinchResizeWindowId = null
            activePinchDragWindowId = null
          } else {
            val pt = mapNormToRoot(event.normX, event.normY)
            touchDispatcher.dispatchPointerUp(rootView, pt.x, pt.y)
          }
        }
        is XrGestureEvent.MiddlePinch -> {
          gestureToast = viewModel.handleMiddlePinchAction()
        }
        is XrGestureEvent.FistMove -> {
          val (dYaw, dPitch) =
            XrHandTracker.normDeltaToAnchorDeg(event.deltaNormX, event.deltaNormY)
          viewModel.moveTopWindowByDelta(dYaw, dPitch)
        }
        is XrGestureEvent.OpenPalmMenu -> {
          showXrQuickMenu = !showXrQuickMenu
          gestureToast = if (showXrQuickMenu) "XR Gesture Menu" else "Menu Closed"
        }
      }
    }
  }

  val isHudPureBlack =
    settings.opticalMode == OpticalMode.HUD && settings.hudBlackoutBackdrop

  Box(
    modifier =
      Modifier
        .fillMaxSize()
        .background(if (isHudPureBlack) PureBlackHud else ObsidianVoid)
        .onPreviewKeyEvent { keyEvent ->
          if (keyEvent.type == KeyEventType.KeyDown &&
            keyEvent.isCtrlPressed &&
            keyEvent.isShiftPressed
          ) {
            when (keyEvent.key) {
              Key.R -> {
                viewModel.recenterHorizon()
                gestureToast = "Origin Recentered"
                true
              }
              Key.A -> {
                viewModel.anchorAllWindowsHere()
                gestureToast = "Windows Anchored Here"
                true
              }
              Key.H -> {
                chromeVisible = !chromeVisible
                true
              }
              Key.L -> {
                showVncSheet = true
                true
              }
              else -> false
            }
          } else {
            false
          }
        }
  ) {
    // 1. Spatial Viewport (supports Normal AR, X/Y/Both HUD Reflection, Dual-Eye VR Stereo, and XR Hand Overlay)
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .graphicsLayer {
            // Reflect about X-axis => vertical flip (scaleY = -1f)
            // Reflect about Y-axis => horizontal flip (scaleX = -1f)
            scaleY = if (settings.flipXAxis) -1f else 1f
            scaleX = if (settings.flipYAxis) -1f else 1f
          }
    ) {
      if (settings.opticalMode == OpticalMode.VR) {
        VrStereoViewport(
          windows = windows,
          pose = pose,
          settings = settings,
          handState = handState,
          apolloStatuses = apolloStatuses,
          installedArtemis = installedArtemis,
          oracleMessages = oracleMessages,
          oracleUiState = oracleUiState,
          briefingConfirmed = briefingConfirmed,
          hasCameraPermission = hasCameraPermission,
          webViewRegistry = webViewRegistry,
          streamRegistry = streamRegistry,
          leftEyePreviewView = leftEyePreviewView,
          activePinchDragWindowId = activePinchDragWindowId,
          activePinchResizeWindowId = activePinchResizeWindowId,
          onWindowBoundsUpdated = { winId, bounds -> windowBoundsMap[winId] = bounds },
          onLeftPreviewViewReady = { leftEyePreviewView = it },
          onLeftViewportPositioned = { coords ->
            activeViewportCoords = coords
            if (coords.size.height > 0) {
              activeViewportAspect = coords.size.width.toFloat() / coords.size.height.toFloat()
            }
          },
          onHandAnalysisFrame = { img, isFront ->
            viewModel.processCameraFrameForHands(img, isFront, activeViewportAspect)
          },
          onOpenLauncher = { showVncSheet = true },
          onOpenVoiceHud = { showVoiceOverlay = true },
          onShowToast = { gestureToast = it },
          viewModel = viewModel,
        )
      } else {
        SingleSpatialViewport(
          windows = windows,
          pose = pose,
          settings = settings,
          handState = handState,
          apolloStatuses = apolloStatuses,
          installedArtemis = installedArtemis,
          oracleMessages = oracleMessages,
          oracleUiState = oracleUiState,
          briefingConfirmed = briefingConfirmed,
          hasCameraPermission = hasCameraPermission,
          isHudPureBlack = isHudPureBlack,
          webViewRegistry = webViewRegistry,
          streamRegistry = streamRegistry,
          activePinchDragWindowId = activePinchDragWindowId,
          activePinchResizeWindowId = activePinchResizeWindowId,
          onWindowBoundsUpdated = { winId, bounds -> windowBoundsMap[winId] = bounds },
          onPreviewViewReady = { leftEyePreviewView = it },
          onViewportPositioned = { coords ->
            activeViewportCoords = coords
            if (coords.size.height > 0) {
              activeViewportAspect = coords.size.width.toFloat() / coords.size.height.toFloat()
            }
          },
          onHandAnalysisFrame = { img, isFront ->
            viewModel.processCameraFrameForHands(img, isFront, activeViewportAspect)
          },
          onOpenLauncher = { showVncSheet = true },
          onOpenVoiceHud = { showVoiceOverlay = true },
          onShowToast = { gestureToast = it },
          viewModel = viewModel,
        )
      }
    }

    // 2. Top Floating Optical & Hand Status Bar
    AnimatedVisibility(
      visible = chromeVisible,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier =
        Modifier
          .align(Alignment.TopCenter)
          .windowInsetsPadding(WindowInsets.statusBars)
          .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        TopOpticalBar(
          settings = settings,
          pose = pose,
          handState = handState,
          windowCount = windows.size,
          onToggleStealth = { viewModel.toggleStealthMode() },
          onHideChrome = { chromeVisible = false },
          onAnchorHere = {
            viewModel.anchorAllWindowsHere()
            gestureToast = "Windows Anchored Here"
          },
          onToggleOrientationLock = {
            val next = viewModel.toggleOrientationLock()
            gestureToast =
              if (next == OrientationLockMode.AUTO_ROTATE) "Auto-Rotate Enabled"
              else "Orientation Locked"
          },
          onRecenter = { viewModel.recenterHorizon() },
          onToggleHandMenu = { showXrQuickMenu = !showXrQuickMenu },
        )

        if (!hasCameraPermission &&
          (settings.cameraPassthroughEnabled || settings.handTrackingEnabled) &&
          !isHudPureBlack
        ) {
          CameraPermissionBanner(
            onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) }
          )
        }

        // Recovery prompt if windows are anchored out of current field of view
        val allWindowsOffScreen =
          windows.isNotEmpty() &&
            settings.spatialTrackingEnabled &&
            settings.anchorMode == AnchorMode.WORLD &&
            windows.all { w ->
              abs(normalizeAngleDeg(w.yawAnchorDeg - pose.yawDeg)) > 36f ||
                abs(w.pitchAnchorDeg - pose.pitchDeg) > 34f
            }

        if (allWindowsOffScreen) {
          Surface(
            shape = RoundedCornerShape(999.dp),
            color = DeepSpaceSurface.copy(alpha = 0.90f),
            border = BorderStroke(1.dp, OpticalCyan.copy(alpha = 0.75f)),
            modifier =
              Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable {
                  viewModel.anchorAllWindowsHere()
                  gestureToast = "Windows Anchored Here"
                }
                .testTag("chip_anchor_recovery"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Default.PushPin,
                contentDescription = null,
                tint = OpticalCyan,
                modifier = Modifier.size(16.dp),
              )
              Text(
                text = "Windows off-view • Tap to Anchor Here",
                style = MaterialTheme.typography.labelMedium,
                color = OpticalCyan,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }

        if (gestureToast != null) {
          Surface(
            shape = RoundedCornerShape(999.dp),
            color = DeepSpaceSurface.copy(alpha = 0.88f),
            border = BorderStroke(1.dp, OpticalTeal.copy(alpha = 0.7f)),
          ) {
            Text(
              text = gestureToast.orEmpty(),
              style = MaterialTheme.typography.labelMedium,
              color = OpticalTeal,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
          }
        }
      }
    }

    // 3. XR Quick Gesture Menu (summoned via Open Palm dwell or Hand chip)
    if (showXrQuickMenu) {
      XrQuickGestureMenu(
        onRecenter = { viewModel.recenterHorizon() },
        onOpenVnc = { showVncSheet = true },
        onCycleOpticalMode = { viewModel.cycleQuickOpticalMode() },
        onToggleChrome = { chromeVisible = !chromeVisible },
        onDismiss = { showXrQuickMenu = false },
        modifier = Modifier.align(Alignment.Center),
      )
    }

    // 4. Optional XR Hand Gesture Test Pad (only visible when opened from Optics)
    if (showHandSimPad) {
      XrHandSimulatorPad(
        onUpdateSim = { active, cx, cy, pinch, override ->
          viewModel.updateSimulatedHand(active, cx, cy, pinch, override)
        },
        onTriggerMenu = { showXrQuickMenu = true },
        onClose = { showHandSimPad = false },
        modifier =
          Modifier
            .align(Alignment.CenterEnd)
            .padding(end = 8.dp),
      )
    }

    // 5. Minimal Restore Chrome Pill when UI is hidden for Pure HUD / VR viewing
    if (!chromeVisible) {
      Surface(
        shape = CircleShape,
        color = DeepSpaceSurface.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, HairlineBorder),
        modifier =
          Modifier
            .align(Alignment.TopEnd)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(14.dp)
            .testTag("btn_show_chrome"),
      ) {
        IconButton(
          onClick = { chromeVisible = true },
          modifier = Modifier.size(48.dp),
        ) {
          Icon(
            imageVector = Icons.Default.Visibility,
            contentDescription = "Show HUD Controls",
            tint = OpticalCyan,
          )
        }
      }
    }

    // 6. Bottom Floating Mode & VNC Spatial Dock
    AnimatedVisibility(
      visible = chromeVisible,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier =
        Modifier
          .align(Alignment.BottomCenter)
          .windowInsetsPadding(WindowInsets.navigationBars)
          .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
      BottomSpatialDock(
        settings = settings,
        onSelectNormal = { viewModel.selectQuickMode(OpticalMode.NORMAL, flipX = false, flipY = false) },
        onSelectXAxis = { viewModel.selectQuickMode(OpticalMode.HUD, flipX = true, flipY = false) },
        onSelectYAxis = { viewModel.selectQuickMode(OpticalMode.HUD, flipX = false, flipY = true) },
        onSelectBothAxes = { viewModel.selectQuickMode(OpticalMode.HUD, flipX = true, flipY = true) },
        onSelectVr = { viewModel.setOpticalMode(OpticalMode.VR) },
        onOpenLauncher = { showVncSheet = true },
        onOpenOracleHub = { viewModel.openOrFocusOracleWindow(WindowKind.ORACLE_BRIEFING) },
        onOpenVoiceHud = { showVoiceOverlay = true },
        onOpenOptics = { showOpticsSheet = true },
      )
    }

    if (showVoiceOverlay) {
      VoiceCommandOverlay(
        transcript = voiceTranscript,
        directives = voiceDirectives,
        onLiveTranscriptChange = { viewModel.updateVoiceLiveTranscript(it) },
        onExecuteCommand = { raw ->
          viewModel.executeVoiceCommandInput(
            rawText = raw,
            onOpenLauncher = { showVncSheet = true },
            onToggleChrome = { chromeVisible = !chromeVisible },
          )
        },
        onDismiss = { showVoiceOverlay = false },
      )
    }
  }

  if (showVncSheet) {
    VncLauncherSheet(
      savedProfiles = savedProfiles,
      installedArtemis = installedArtemis,
      onDismiss = { showVncSheet = false },
      onLaunchDirectVnc = { label, host, port, pass, save, user ->
        viewModel.launchDirectVncWindow(label, host, port, pass, save, user)
      },
      onLaunchApolloArtemis = { label, host, httpPort, webPort, user, pass, save ->
        viewModel.launchApolloArtemisWindow(label, host, httpPort, webPort, user, pass, save)
      },
      onLaunchApolloWebUi = { label, host, webPort, user, pass, save ->
        viewModel.launchApolloWebUiWindow(label, host, webPort, user, pass, save)
      },
      onLaunchArtemisApp = {
        gestureToast = viewModel.launchArtemisOrOpenReleases()
      },
      onLaunchWebRtcStream = { label, url, mode, stun, turn, tUser, tPass, auth, codec, relay, offer, lanTls, save ->
        viewModel.launchWebRtcStreamWindow(
          label = label,
          signalingUrl = url,
          signalingMode = mode,
          stunUrl = stun,
          turnUrl = turn,
          turnUser = tUser,
          turnPass = tPass,
          authToken = auth,
          preferredCodec = codec,
          forceRelay = relay,
          createOfferOnConnect = offer,
          allowSelfSignedLanTls = lanTls,
          saveProfile = save,
        )
      },
      onLaunchWebUrl = { label, url, isVnc, save ->
        viewModel.launchWebVncOrBrowserWindow(label, url, isVnc, save)
      },
      onLaunchLocalDemoVnc = { viewModel.launchLocalDemoVncWindow() },
      onLaunchWidget = { kind -> viewModel.launchWidgetWindow(kind) },
      onOpenProfile = { profile -> viewModel.openSavedProfile(profile) },
      onDeleteProfile = { id -> viewModel.deleteSavedProfile(id) },
    )
  }

  if (showOpticsSheet) {
    OpticsControlSheet(
      settings = settings,
      pose = pose,
      onDismiss = { showOpticsSheet = false },
      onSelectMode = { mode -> viewModel.setOpticalMode(mode) },
      onSetReflection = { fx, fy ->
        val mode =
          if (settings.opticalMode == OpticalMode.VR) OpticalMode.VR
          else if (fx || fy) OpticalMode.HUD
          else OpticalMode.NORMAL
        viewModel.selectQuickMode(mode, fx, fy)
      },
      onSetAnchorMode = { mode -> viewModel.setAnchorMode(mode) },
      onSetOrientationLockMode = { mode -> viewModel.setOrientationLockMode(mode) },
      onUpdateSettings = { block -> viewModel.updateSettings(block) },
      onOpenHandTestPad = { showHandSimPad = true },
      onAnchorAllHere = {
        viewModel.anchorAllWindowsHere()
        gestureToast = "Windows Anchored Here"
      },
      onRecenter = { viewModel.recenterHorizon() },
    )
  }
}

@Composable
private fun SingleSpatialViewport(
  windows: List<SpatialWindow>,
  pose: SpatialPose,
  settings: WorkspaceSettings,
  handState: XrHandState,
  apolloStatuses: Map<String, ApolloServerStatus>,
  installedArtemis: ArtemisClientInfo?,
  oracleMessages: List<OracleChatMessage>,
  oracleUiState: OracleUiState,
  briefingConfirmed: Boolean,
  hasCameraPermission: Boolean,
  isHudPureBlack: Boolean,
  webViewRegistry: SpatialWebViewRegistry,
  streamRegistry: SpatialStreamTextureRegistry,
  activePinchDragWindowId: String?,
  activePinchResizeWindowId: String?,
  onWindowBoundsUpdated: (String, WindowDragTargetBounds) -> Unit,
  onPreviewViewReady: (PreviewView?) -> Unit,
  onViewportPositioned: (LayoutCoordinates) -> Unit,
  onHandAnalysisFrame: (ImageProxy, Boolean) -> Unit,
  onOpenLauncher: () -> Unit,
  onOpenVoiceHud: () -> Unit,
  onShowToast: (String) -> Unit,
  viewModel: SpatialWorkspaceViewModel,
) {
  val densityPx = LocalDensity.current.density
  BoxWithConstraints(
    modifier = Modifier.fillMaxSize().onGloballyPositioned(onViewportPositioned)
  ) {
    val widthPx = constraints.maxWidth.toFloat()
    val heightPx = constraints.maxHeight.toFloat()

    CameraPassthroughLayer(
      enabled = settings.cameraPassthroughEnabled,
      hasPermission = hasCameraPermission,
      pureBlackHud = isHudPureBlack,
      handTrackingEnabled = settings.handTrackingEnabled,
      preferFrontCameraForHandsOnly = settings.hudFrontCameraHands,
      pose = pose,
      showSpatialGrid = true,
      onPreviewViewReady = onPreviewViewReady,
      onHandAnalysisFrame = onHandAnalysisFrame,
    )

    windows.sortedBy { it.zIndex }.forEach { win ->
      key(win.id) {
        SpatialWindowCard(
          window = win,
          pose = pose,
          settings = settings,
          viewportWidthPx = widthPx,
          viewportHeightPx = heightPx,
          eyeParallaxOffsetPx = 0f,
          isMirrorEye = false,
          webViewRegistry = webViewRegistry,
          streamRegistry = streamRegistry,
          apolloStatus = apolloStatuses[win.id],
          installedArtemis = installedArtemis,
          allWindows = windows,
          oracleMessages = oracleMessages,
          oracleUiState = oracleUiState,
          briefingConfirmed = briefingConfirmed,
          isHandDragging = activePinchDragWindowId == win.id,
          isHandResizing = activePinchResizeWindowId == win.id,
          onBoundsUpdated = { bounds -> onWindowBoundsUpdated(win.id, bounds) },
          onBringToFront = { viewModel.bringToFront(win.id) },
          onDragDeltaDegrees = { dYaw, dPitch -> viewModel.moveWindowAnchor(win.id, dYaw, dPitch) },
          onResizeCornerDeltaPx = { dxPx, dyPx ->
            viewModel.resizeWindowFromCornerPx(win.id, dxPx, dyPx, widthPx, heightPx, densityPx)
          },
          onCycleSize = { viewModel.cycleWindowSize(win.id) },
          onToggleMinimize = { viewModel.toggleMinimize(win.id) },
          onToggleInteractionLock = { viewModel.toggleContentInteraction(win.id) },
          onPinAtGaze = { viewModel.pinWindowAtCurrentGaze(win.id) },
          onReload = { viewModel.reloadWindow(win.id) },
          onUpdateNote = { text -> viewModel.updateNoteText(win.id, text) },
          onRefreshApollo = { viewModel.refreshApolloStatus(win.id) },
          onPairApolloPrismAr = { client -> viewModel.pairApolloWithPrismAR(win.id, client) },
          onStartApolloStream = { entry -> viewModel.launchApolloStreamWindow(win.id, entry) },
          onSubmitApolloPin = { pin, client ->
            viewModel.submitApolloPin(win.id, pin, client, win.vncUsername, win.vncPassword)
          },
          onOpenApolloWebUi = {
            viewModel.launchApolloWebUiWindow(
              label = win.title.removePrefix("Apollo • "),
              host = win.vncHost,
              webPort = win.apolloWebPort,
              adminUser = win.vncUsername,
              adminPass = win.vncPassword,
              saveProfile = false,
            )
          },
          onLaunchArtemisApp = { onShowToast(viewModel.launchArtemisOrOpenReleases()) },
          onOpenTigerVncHost = {
            viewModel.launchDirectVncWindow(
              label = win.vncHost,
              host = win.vncHost,
              port = 5900,
              password = "",
              saveProfile = false,
            )
          },
          onConfirmBriefingSync = { viewModel.confirmBriefingSync() },
          onToggleStealthMode = { viewModel.toggleStealthMode() },
          onOpenOracleWindow = { kind, prompt -> viewModel.openOrFocusOracleWindow(kind, prompt) },
          onOpenVncLauncher = onOpenLauncher,
          onOpenVoiceHud = onOpenVoiceHud,
          onSendOracleMessage = { prompt, bmp, lbl, sz ->
            viewModel.sendOracleMessage(prompt, bmp, lbl, sz)
          },
          onLogOracleCase = { analysis ->
            viewModel.logAnalysisToSpatialNotes(analysis)
            onShowToast("Logged Case to Spatial Notes")
          },
          onClearOracleSession = { viewModel.clearOracleSession() },
          onClose = { viewModel.closeWindow(win.id) },
        )
      }
    }

    if (settings.handTrackingEnabled) {
      XrHandOverlayCanvas(
        handState = handState,
        showSkeleton = settings.showHandSkeleton,
        eyeParallaxOffsetPx = 0f,
      )
      XrCursorLabelOverlay(
        handState = handState,
        viewportWidthPx = widthPx,
        viewportHeightPx = heightPx,
      )
    }
  }
}

@Composable
private fun VrStereoViewport(
  windows: List<SpatialWindow>,
  pose: SpatialPose,
  settings: WorkspaceSettings,
  handState: XrHandState,
  apolloStatuses: Map<String, ApolloServerStatus>,
  installedArtemis: ArtemisClientInfo?,
  oracleMessages: List<OracleChatMessage>,
  oracleUiState: OracleUiState,
  briefingConfirmed: Boolean,
  hasCameraPermission: Boolean,
  webViewRegistry: SpatialWebViewRegistry,
  streamRegistry: SpatialStreamTextureRegistry,
  leftEyePreviewView: PreviewView?,
  activePinchDragWindowId: String?,
  activePinchResizeWindowId: String?,
  onWindowBoundsUpdated: (String, WindowDragTargetBounds) -> Unit,
  onLeftPreviewViewReady: (PreviewView?) -> Unit,
  onLeftViewportPositioned: (LayoutCoordinates) -> Unit,
  onHandAnalysisFrame: (ImageProxy, Boolean) -> Unit,
  onOpenLauncher: () -> Unit,
  onOpenVoiceHud: () -> Unit,
  onShowToast: (String) -> Unit,
  viewModel: SpatialWorkspaceViewModel,
) {
  val density = LocalDensity.current
  val ipdOffsetPx = with(density) { settings.vrIpdOffsetDp.dp.toPx() }
  val eyePad = settings.vrViewportPaddingDp.dp
  val vrCameraRelay = remember { VrCameraFrameRelay() }

  DisposableEffect(vrCameraRelay) {
    onDispose { vrCameraRelay.clear() }
  }

  Row(modifier = Modifier.fillMaxSize().background(PureBlackHud)) {
    // Left Eye Viewport
    BoxWithConstraints(
      modifier =
        Modifier
          .weight(1f)
          .fillMaxHeight()
          .padding(eyePad)
          .clip(RoundedCornerShape(24.dp))
          .background(ObsidianVoid)
          .onGloballyPositioned(onLeftViewportPositioned)
    ) {
      val wPx = constraints.maxWidth.toFloat()
      val hPx = constraints.maxHeight.toFloat()

      CameraPassthroughLayer(
        enabled = settings.cameraPassthroughEnabled,
        hasPermission = hasCameraPermission,
        pureBlackHud = false,
        handTrackingEnabled = settings.handTrackingEnabled,
        preferFrontCameraForHandsOnly = false,
        pose = pose,
        showSpatialGrid = true,
        vrMirrorRelay = if (settings.cameraPassthroughEnabled && hasCameraPermission) vrCameraRelay else null,
        onPreviewViewReady = onLeftPreviewViewReady,
        onHandAnalysisFrame = onHandAnalysisFrame,
      )

      windows.sortedBy { it.zIndex }.forEach { win ->
        key(win.id) {
          SpatialWindowCard(
            window = win,
            pose = pose,
            settings = settings,
            viewportWidthPx = wPx,
            viewportHeightPx = hPx,
            eyeParallaxOffsetPx = -ipdOffsetPx,
            isMirrorEye = false,
            webViewRegistry = webViewRegistry,
            streamRegistry = streamRegistry,
            apolloStatus = apolloStatuses[win.id],
            installedArtemis = installedArtemis,
            allWindows = windows,
            oracleMessages = oracleMessages,
            oracleUiState = oracleUiState,
            briefingConfirmed = briefingConfirmed,
            isHandDragging = activePinchDragWindowId == win.id,
            isHandResizing = activePinchResizeWindowId == win.id,
            onBoundsUpdated = { bounds -> onWindowBoundsUpdated(win.id, bounds) },
            onBringToFront = { viewModel.bringToFront(win.id) },
            onDragDeltaDegrees = { dYaw, dPitch -> viewModel.moveWindowAnchor(win.id, dYaw, dPitch) },
            onResizeCornerDeltaPx = { dxPx, dyPx ->
              viewModel.resizeWindowFromCornerPx(win.id, dxPx, dyPx, wPx, hPx, density.density)
            },
            onCycleSize = { viewModel.cycleWindowSize(win.id) },
            onToggleMinimize = { viewModel.toggleMinimize(win.id) },
            onToggleInteractionLock = { viewModel.toggleContentInteraction(win.id) },
            onPinAtGaze = { viewModel.pinWindowAtCurrentGaze(win.id) },
            onReload = { viewModel.reloadWindow(win.id) },
            onUpdateNote = { text -> viewModel.updateNoteText(win.id, text) },
            onRefreshApollo = { viewModel.refreshApolloStatus(win.id) },
            onPairApolloPrismAr = { client -> viewModel.pairApolloWithPrismAR(win.id, client) },
            onStartApolloStream = { entry -> viewModel.launchApolloStreamWindow(win.id, entry) },
            onSubmitApolloPin = { pin, client ->
              viewModel.submitApolloPin(win.id, pin, client, win.vncUsername, win.vncPassword)
            },
            onOpenApolloWebUi = {
              viewModel.launchApolloWebUiWindow(
                label = win.title.removePrefix("Apollo • "),
                host = win.vncHost,
                webPort = win.apolloWebPort,
                adminUser = win.vncUsername,
                adminPass = win.vncPassword,
                saveProfile = false,
              )
            },
            onLaunchArtemisApp = { onShowToast(viewModel.launchArtemisOrOpenReleases()) },
            onOpenTigerVncHost = {
              viewModel.launchDirectVncWindow(
                label = win.vncHost,
                host = win.vncHost,
                port = 5900,
                password = "",
                saveProfile = false,
              )
            },
            onConfirmBriefingSync = { viewModel.confirmBriefingSync() },
            onToggleStealthMode = { viewModel.toggleStealthMode() },
            onOpenOracleWindow = { kind, prompt -> viewModel.openOrFocusOracleWindow(kind, prompt) },
            onOpenVncLauncher = onOpenLauncher,
            onOpenVoiceHud = onOpenVoiceHud,
            onSendOracleMessage = { prompt, bmp, lbl, sz ->
              viewModel.sendOracleMessage(prompt, bmp, lbl, sz)
            },
            onLogOracleCase = { analysis ->
              viewModel.logAnalysisToSpatialNotes(analysis)
              onShowToast("Logged Case to Spatial Notes")
            },
            onClearOracleSession = { viewModel.clearOracleSession() },
            onClose = { viewModel.closeWindow(win.id) },
          )
        }
      }

      if (settings.handTrackingEnabled) {
        XrHandOverlayCanvas(
          handState = handState,
          showSkeleton = settings.showHandSkeleton,
          eyeParallaxOffsetPx = -ipdOffsetPx * 0.45f,
        )
      }
    }

    // Center Optical Bridge Divider
    Box(modifier = Modifier.width(2.dp).fillMaxHeight().background(OpticalCyan.copy(alpha = 0.25f)))

    // Right Eye Viewport (mirrors live CameraX ImageAnalysis/TextureView + WebViews + Apollo Stream + Hand Cursor stereoscopically)
    BoxWithConstraints(
      modifier =
        Modifier
          .weight(1f)
          .fillMaxHeight()
          .padding(eyePad)
          .clip(RoundedCornerShape(24.dp))
          .background(ObsidianVoid)
    ) {
      val wPx = constraints.maxWidth.toFloat()
      val hPx = constraints.maxHeight.toFloat()

      if (settings.cameraPassthroughEnabled && hasCameraPermission) {
        CameraMirrorEyeView(
          sourcePreviewView = leftEyePreviewView,
          frameRelay = vrCameraRelay,
        )
      }
      SpatialHorizonReticle(
        pose = pose,
        subtle = settings.cameraPassthroughEnabled && hasCameraPermission,
      )

      windows.sortedBy { it.zIndex }.forEach { win ->
        key(win.id) {
          SpatialWindowCard(
            window = win,
            pose = pose,
            settings = settings,
            viewportWidthPx = wPx,
            viewportHeightPx = hPx,
            eyeParallaxOffsetPx = ipdOffsetPx,
            isMirrorEye = true,
            webViewRegistry = webViewRegistry,
            streamRegistry = streamRegistry,
            apolloStatus = apolloStatuses[win.id],
            installedArtemis = installedArtemis,
            allWindows = windows,
            oracleMessages = oracleMessages,
            oracleUiState = oracleUiState,
            briefingConfirmed = briefingConfirmed,
            isHandDragging = activePinchDragWindowId == win.id,
            isHandResizing = activePinchResizeWindowId == win.id,
            onBringToFront = {},
            onDragDeltaDegrees = { _, _ -> },
            onCycleSize = {},
            onToggleMinimize = {},
            onToggleInteractionLock = {},
            onPinAtGaze = {},
            onReload = {},
            onUpdateNote = {},
            onClose = {},
          )
        }
      }

      if (settings.handTrackingEnabled) {
        XrHandOverlayCanvas(
          handState = handState,
          showSkeleton = settings.showHandSkeleton,
          eyeParallaxOffsetPx = ipdOffsetPx * 0.45f,
        )
      }
    }
  }
}

@Composable
private fun TopOpticalBar(
  settings: WorkspaceSettings,
  pose: SpatialPose,
  handState: XrHandState,
  windowCount: Int,
  onToggleStealth: () -> Unit,
  onHideChrome: () -> Unit,
  onAnchorHere: () -> Unit,
  onToggleOrientationLock: () -> Unit,
  onRecenter: () -> Unit,
  onToggleHandMenu: () -> Unit,
) {
  val modeBadge =
    when {
      settings.opticalMode == OpticalMode.VR -> "VR 6DoF"
      settings.flipXAxis && settings.flipYAxis -> "HUD X+Y"
      settings.flipXAxis -> "HUD X-AXIS"
      settings.flipYAxis -> "HUD Y-AXIS"
      settings.opticalMode == OpticalMode.HUD -> "HUD"
      else -> "AR 6DoF"
    }

  val badgeColor =
    when {
      settings.opticalMode == OpticalMode.VR -> OpticalTeal
      settings.flipXAxis || settings.flipYAxis -> HudAmber
      else -> OpticalCyan
    }

  val handColor =
    when {
      !settings.handTrackingEnabled -> TextSecondary
      handState.isPinching -> OpticalTeal
      handState.isTracked -> HudPhosphorGreen
      else -> OpticalCyan
    }

  val isOrientationLocked = settings.orientationLockMode != OrientationLockMode.AUTO_ROTATE

  Surface(
    shape = RoundedCornerShape(999.dp),
    color = DeepSpaceSurface.copy(alpha = if (settings.stealthModeEnabled) 0.52f else 0.80f),
    border = BorderStroke(1.dp, if (settings.stealthModeEnabled) OracleSecondary.copy(alpha = 0.55f) else HairlineBorder),
    modifier = Modifier.widthIn(max = 600.dp),
  ) {
    Row(
      modifier =
        Modifier
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = 12.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Box(
        modifier =
          Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(if (pose.hasSensor) HudPhosphorGreen else HudAmber)
      )
      Text(
        text = "PRISMAR",
        style = MaterialTheme.typography.titleSmall,
        color = TextPrimary,
        fontWeight = FontWeight.Bold,
      )
      Surface(
        shape = RoundedCornerShape(6.dp),
        color = badgeColor.copy(alpha = 0.18f),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f)),
      ) {
        Text(
          text = modeBadge,
          style = MaterialTheme.typography.labelSmall,
          color = badgeColor,
          modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
      }
      // XR Hand Tracking Live Pill (tap to open XR Gesture Menu)
      Surface(
        shape = RoundedCornerShape(6.dp),
        color = handColor.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, handColor.copy(alpha = 0.5f)),
        modifier =
          Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onToggleHandMenu)
            .testTag("top_hand_status_chip"),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = Icons.Default.PanTool,
            contentDescription = "XR Hand Tracking Menu",
            tint = handColor,
            modifier = Modifier.size(12.dp),
          )
          Text(
            text =
              when {
                !settings.handTrackingEnabled -> "HAND OFF"
                handState.isTracked -> handState.gesture.label
                else -> "HAND READY"
              },
            style = MaterialTheme.typography.labelSmall,
            color = handColor,
          )
        }
      }
      if (settings.stealthModeEnabled) {
        Surface(
          shape = RoundedCornerShape(6.dp),
          color = OracleSecondary.copy(alpha = 0.16f),
          border = BorderStroke(1.dp, OracleSecondary.copy(alpha = 0.6f)),
          modifier =
            Modifier
              .clip(RoundedCornerShape(6.dp))
              .clickable(onClick = onToggleStealth)
              .testTag("top_stealth_chip"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = Icons.Default.DoNotDisturbOn,
              contentDescription = "Stealth mode active",
              tint = OracleSecondary,
              modifier = Modifier.size(12.dp),
            )
            Text(
              text = "STEALTH",
              style = MaterialTheme.typography.labelSmall,
              color = OracleSecondary,
            )
          }
        }
      }
      Text(
        text = "${windowCount}w",
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
      )
      IconButton(
        onClick = onToggleOrientationLock,
        modifier = Modifier.size(48.dp).testTag("top_orientation_lock_btn"),
      ) {
        Icon(
          imageVector =
            if (isOrientationLocked) Icons.Default.ScreenLockRotation
            else Icons.Default.ScreenRotation,
          contentDescription =
            if (isOrientationLocked) "Orientation locked (tap for Auto-Rotate)"
            else "Auto-Rotate active (tap to Lock)",
          tint = if (isOrientationLocked) HudAmber else OpticalCyan,
          modifier = Modifier.size(18.dp),
        )
      }
      IconButton(
        onClick = onAnchorHere,
        modifier = Modifier.size(48.dp).testTag("top_anchor_here_btn"),
      ) {
        Icon(
          imageVector = Icons.Default.PushPin,
          contentDescription = "Anchor all windows in front of gaze",
          tint = OpticalTeal,
          modifier = Modifier.size(18.dp),
        )
      }
      IconButton(
        onClick = onRecenter,
        modifier = Modifier.size(48.dp).testTag("top_recenter_btn"),
      ) {
        Icon(
          imageVector = Icons.Default.MyLocation,
          contentDescription = "Recenter 6DoF Origin",
          tint = OpticalCyan,
          modifier = Modifier.size(18.dp),
        )
      }
      IconButton(
        onClick = onHideChrome,
        modifier = Modifier.size(48.dp).testTag("btn_hide_chrome"),
      ) {
        Icon(
          imageVector = Icons.Default.VisibilityOff,
          contentDescription = "Hide HUD controls for pure reflection",
          tint = TextSecondary,
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }
}

@Composable
private fun CameraPermissionBanner(onRequestPermission: () -> Unit) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = ElevatedGlassSurface.copy(alpha = 0.92f),
    border = BorderStroke(1.dp, OpticalCyan.copy(alpha = 0.55f)),
    modifier = Modifier.widthIn(max = 520.dp),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = Icons.Default.CameraAlt,
        contentDescription = null,
        tint = OpticalCyan,
        modifier = Modifier.size(20.dp),
      )
      Text(
        text = "Enable camera for AR passthrough & hand tracking",
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
        modifier = Modifier.weight(1f),
      )
      Button(
        onClick = onRequestPermission,
        colors = ButtonDefaults.buttonColors(containerColor = OpticalCyan, contentColor = ObsidianVoid),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.height(40.dp).testTag("btn_enable_camera"),
      ) {
        Text("Allow", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
      }
    }
  }
}

@Composable
private fun BottomSpatialDock(
  settings: WorkspaceSettings,
  onSelectNormal: () -> Unit,
  onSelectXAxis: () -> Unit,
  onSelectYAxis: () -> Unit,
  onSelectBothAxes: () -> Unit,
  onSelectVr: () -> Unit,
  onOpenLauncher: () -> Unit,
  onOpenOracleHub: () -> Unit,
  onOpenVoiceHud: () -> Unit,
  onOpenOptics: () -> Unit,
) {
  val isNormal =
    settings.opticalMode == OpticalMode.NORMAL && !settings.flipXAxis && !settings.flipYAxis
  val isXOnly =
    settings.opticalMode != OpticalMode.VR && settings.flipXAxis && !settings.flipYAxis
  val isYOnly =
    settings.opticalMode != OpticalMode.VR && !settings.flipXAxis && settings.flipYAxis
  val isBoth =
    settings.opticalMode != OpticalMode.VR && settings.flipXAxis && settings.flipYAxis
  val isVr = settings.opticalMode == OpticalMode.VR

  Surface(
    shape = RoundedCornerShape(20.dp),
    color = DeepSpaceSurface.copy(alpha = if (settings.stealthModeEnabled) 0.56f else 0.86f),
    border = BorderStroke(1.dp, if (settings.stealthModeEnabled) OracleSecondary.copy(alpha = 0.45f) else HairlineBorder),
    shadowElevation = 12.dp,
    modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      // Quick Display / Reflection Mode Selector: Normal | X-Axis | Y-Axis | Both | VR
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        QuickModePill(
          label = "Normal",
          selected = isNormal,
          accent = OpticalCyan,
          testTag = "dock_mode_normal",
          onClick = onSelectNormal,
        )
        QuickModePill(
          label = "X-Axis ↕",
          selected = isXOnly,
          accent = HudAmber,
          testTag = "dock_mode_x",
          onClick = onSelectXAxis,
        )
        QuickModePill(
          label = "Y-Axis ↔",
          selected = isYOnly,
          accent = HudAmber,
          testTag = "dock_mode_y",
          onClick = onSelectYAxis,
        )
        QuickModePill(
          label = "Both X+Y",
          selected = isBoth,
          accent = HudAmber,
          testTag = "dock_mode_both",
          onClick = onSelectBothAxes,
        )
        QuickModePill(
          label = "VR Stereo",
          selected = isVr,
          accent = OpticalTeal,
          testTag = "dock_mode_vr",
          onClick = onSelectVr,
        )
      }

      // Primary Workspace Actions
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Button(
          onClick = onOpenLauncher,
          modifier = Modifier.weight(1.2f).height(48.dp).testTag("btn_open_vnc_launcher"),
          colors = ButtonDefaults.buttonColors(containerColor = OpticalCyan, contentColor = ObsidianVoid),
          shape = RoundedCornerShape(12.dp),
        ) {
          Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text("VNC / Win", fontWeight = FontWeight.Bold, maxLines = 1)
        }

        Surface(
          shape = RoundedCornerShape(12.dp),
          color = ElevatedGlassSurface,
          border = BorderStroke(1.dp, OraclePrimary.copy(alpha = 0.55f)),
          modifier =
            Modifier
              .weight(0.95f)
              .height(48.dp)
              .clip(RoundedCornerShape(12.dp))
              .clickable(onClick = onOpenOracleHub)
              .testTag("btn_open_oracle_hub"),
        ) {
          Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
          ) {
            Icon(
              imageVector = Icons.Default.Psychology,
              contentDescription = "Open Oracle Hub",
              tint = OraclePrimary,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text("Oracle", style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1)
          }
        }

        Surface(
          shape = RoundedCornerShape(12.dp),
          color = ElevatedGlassSurface,
          border = BorderStroke(1.dp, OracleSecondary.copy(alpha = 0.55f)),
          modifier =
            Modifier
              .size(48.dp)
              .clip(RoundedCornerShape(12.dp))
              .clickable(onClick = onOpenVoiceHud)
              .testTag("btn_open_voice_hud"),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.Default.GraphicEq,
              contentDescription = "Open Voice HUD",
              tint = OracleSecondary,
              modifier = Modifier.size(20.dp),
            )
          }
        }

        Surface(
          shape = RoundedCornerShape(12.dp),
          color = ElevatedGlassSurface,
          border = BorderStroke(1.dp, HairlineBorder),
          modifier =
            Modifier
              .weight(0.85f)
              .height(48.dp)
              .clip(RoundedCornerShape(12.dp))
              .clickable(onClick = onOpenOptics)
              .testTag("btn_open_optics"),
        ) {
          Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
          ) {
            Icon(
              imageVector = Icons.Default.Tune,
              contentDescription = "Optics & HUD Settings",
              tint = OpticalCyan,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text("Optics", style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1)
          }
        }
      }
    }
  }
}

@Composable
private fun QuickModePill(
  label: String,
  selected: Boolean,
  accent: Color,
  testTag: String,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = if (selected) accent.copy(alpha = 0.22f) else ElevatedGlassSurface,
    border =
      BorderStroke(
        width = if (selected) 1.5.dp else 1.dp,
        color = if (selected) accent else HairlineBorder,
      ),
    modifier =
      Modifier
        .height(48.dp)
        .clip(RoundedCornerShape(10.dp))
        .clickable(onClick = onClick)
        .testTag(testTag),
  ) {
    Box(
      modifier = Modifier.padding(horizontal = 12.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) accent else TextSecondary,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
      )
    }
  }
}

private tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }

private fun normalizeAngleDeg(deg: Float): Float {
  var d = deg % 360f
  if (d > 180f) d -= 360f
  if (d < -180f) d += 360f
  return d
}
