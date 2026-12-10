package com.example.viewmodel

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.apollo.ApolloArtemisClient
import com.example.apollo.ApolloCertIdentity
import com.example.data.WorkspacePreferencesRepository
import com.example.hand.XrGestureEvent
import com.example.hand.XrHandTracker
import com.example.model.AnchorMode
import com.example.model.ApolloAppEntry
import com.example.model.ApolloServerStatus
import com.example.model.ArtemisClientInfo
import com.example.model.OpticalMode
import com.example.model.OrientationLockMode
import com.example.model.SpatialPose
import com.example.model.SpatialStageMetrics
import com.example.model.SpatialWindow
import com.example.model.VncConnectionMode
import com.example.model.VncProfile
import com.example.model.WebRtcSignalingMode
import com.example.model.WindowKind
import com.example.model.WindowSizePreset
import com.example.model.WorkspaceSettings
import com.example.model.XrHandGesture
import com.example.model.XrHandState
import com.example.oracle.DetectiveScanAnalysis
import com.example.oracle.OracleAiRepository
import com.example.oracle.OracleChatMessage
import com.example.oracle.OracleMessageRole
import com.example.oracle.OracleUiState
import com.example.oracle.ParsedVoiceCommand
import com.example.oracle.VoiceDirectiveItem
import com.example.oracle.VoiceDirectiveStatus
import com.example.sensors.SpatialSensorTracker
import com.example.vnc.LocalDemoRfbServer
import com.example.vnc.LocalVncBridgeServer
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class SpatialWorkspaceViewModel(application: Application) : AndroidViewModel(application) {

  private val repository = WorkspacePreferencesRepository(application)
  private val sensorTracker = SpatialSensorTracker(application)
  private val handTracker = XrHandTracker(application)
  private val vncBridge = LocalVncBridgeServer(application)
  private val demoRfbServer = LocalDemoRfbServer()
  @Volatile
  private var apolloIdentity: ApolloCertIdentity = ApolloCertIdentity.getOrCreate(application)

  val handState: StateFlow<XrHandState> = handTracker.handState
  val handEvents: kotlinx.coroutines.flow.SharedFlow<XrGestureEvent> = handTracker.events

  val settings: StateFlow<WorkspaceSettings> =
    repository.settingsFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = WorkspaceSettings(),
    )

  val savedProfiles: StateFlow<List<VncProfile>> =
    repository.savedProfilesFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList(),
    )

  val pose: StateFlow<SpatialPose> = sensorTracker.pose

  private val _windows = MutableStateFlow<List<SpatialWindow>>(emptyList())
  val windows: StateFlow<List<SpatialWindow>> = _windows.asStateFlow()

  private val _apolloStatuses = MutableStateFlow<Map<String, ApolloServerStatus>>(emptyMap())
  val apolloStatuses: StateFlow<Map<String, ApolloServerStatus>> = _apolloStatuses.asStateFlow()

  private val _installedArtemis =
    MutableStateFlow(ApolloArtemisClient.detectInstalledArtemis(application))
  val installedArtemis: StateFlow<ArtemisClientInfo?> = _installedArtemis.asStateFlow()

  private val oracleRepo = OracleAiRepository()
  private val oracleChatHistory = mutableListOf<Content>()
  private var activeOracleJob: Job? = null

  private val _oracleMessages = MutableStateFlow<List<OracleChatMessage>>(emptyList())
  val oracleMessages: StateFlow<List<OracleChatMessage>> = _oracleMessages.asStateFlow()

  private val _oracleUiState = MutableStateFlow<OracleUiState>(OracleUiState.Idle)
  val oracleUiState: StateFlow<OracleUiState> = _oracleUiState.asStateFlow()

  private val _voiceDirectives = MutableStateFlow<List<VoiceDirectiveItem>>(emptyList())
  val voiceDirectives: StateFlow<List<VoiceDirectiveItem>> = _voiceDirectives.asStateFlow()

  private val _voiceTranscript = MutableStateFlow("")
  val voiceTranscript: StateFlow<String> = _voiceTranscript.asStateFlow()

  private val _briefingConfirmed = MutableStateFlow(false)
  val briefingConfirmed: StateFlow<Boolean> = _briefingConfirmed.asStateFlow()

  private var nextZIndex = 10f

  init {
    sensorTracker.start()
    viewModelScope.launch(Dispatchers.IO) {
      val bridgePort = vncBridge.start()
      val demoPort = demoRfbServer.start()
      val demoUrl =
        vncBridge.buildVncBrowserUrl(
          host = "127.0.0.1",
          targetPort = demoPort,
          password = "",
          label = "Local RFB Workstation",
        )
      if (bridgePort > 0 && _windows.value.isEmpty()) {
        _windows.value =
          listOf(
            SpatialWindow(
              id = "hud-telemetry-default",
              title = "HUD Telemetry",
              kind = WindowKind.HUD_TELEMETRY,
              yawAnchorDeg = -6f,
              pitchAnchorDeg = -14f,
              depthMeters = 1.25f,
              sizePreset = WindowSizePreset.COMPACT,
              zIndex = 2f,
            ),
            SpatialWindow(
              id = "vnc-local-workstation",
              title = "VNC Browser • Local RFB",
              kind = WindowKind.VNC_BROWSER,
              yawAnchorDeg = 4f,
              pitchAnchorDeg = 8f,
              depthMeters = 1.55f,
              sizePreset = WindowSizePreset.MEDIUM,
              zIndex = 3f,
              browserUrl = demoUrl,
              vncMode = VncConnectionMode.LOCAL_DEMO_RFB,
              vncHost = "127.0.0.1",
              vncPort = demoPort,
            ),
          )
      }
    }

    // Soft-follow anchoring loop when AnchorMode.FOLLOW is active
    viewModelScope.launch {
      while (true) {
        delay(33L)
        val s = settings.value
        if (s.spatialTrackingEnabled && s.anchorMode == AnchorMode.FOLLOW) {
          val p = pose.value
          _windows.update { list ->
            var changed = false
            val updated =
              list.map { w ->
                val dy = normalizeDeltaDeg(p.yawDeg - w.yawAnchorDeg)
                val dp = p.pitchDeg - w.pitchAnchorDeg
                if (kotlin.math.abs(dy) > 10f || kotlin.math.abs(dp) > 8f) {
                  changed = true
                  w.copy(
                    yawAnchorDeg = normalizeDeltaDeg(w.yawAnchorDeg + dy * 0.045f),
                    pitchAnchorDeg = (w.pitchAnchorDeg + dp * 0.045f).coerceIn(-65f, 65f),
                  )
                } else {
                  w
                }
              }
            if (changed) updated else list
          }
        }
      }
    }
  }

  fun onResumeTracking() {
    sensorTracker.start()
    refreshArtemisInstallation()
  }

  fun onPauseTracking() {
    sensorTracker.stop()
  }

  fun recenterHorizon() {
    sensorTracker.recenter()
  }

  fun anchorAllWindowsHere() {
    sensorTracker.recenter()
    _windows.update { list ->
      if (list.isEmpty()) return@update list
      val count = list.size
      list.mapIndexed { idx, w ->
        val spread = if (count <= 1) 0f else (idx - (count - 1) / 2f) * 14f
        val basePitch =
          when (w.kind) {
            WindowKind.HUD_TELEMETRY -> -12f
            else -> 4f
          }
        w.copy(
          yawAnchorDeg = spread.coerceIn(-45f, 45f),
          pitchAnchorDeg = basePitch,
        )
      }
    }
  }

  fun setAnchorMode(mode: AnchorMode) {
    updateSettings {
      copy(
        anchorMode = mode,
        spatialTrackingEnabled = mode != AnchorMode.LOCKED,
      )
    }
  }

  fun setOrientationLockMode(mode: OrientationLockMode) {
    updateSettings { copy(orientationLockMode = mode) }
  }

  fun toggleOrientationLock(): OrientationLockMode {
    val current = settings.value.orientationLockMode
    val next =
      if (current == OrientationLockMode.AUTO_ROTATE) OrientationLockMode.LOCKED
      else OrientationLockMode.AUTO_ROTATE
    setOrientationLockMode(next)
    return next
  }

  fun selectQuickMode(
    opticalMode: OpticalMode,
    flipX: Boolean,
    flipY: Boolean,
  ) {
    updateSettings {
      copy(
        opticalMode = opticalMode,
        flipXAxis = flipX,
        flipYAxis = flipY,
      )
    }
  }

  fun toggleFlipXAxis() {
    updateSettings {
      val nextX = !flipXAxis
      val nextMode =
        if (opticalMode == OpticalMode.VR) OpticalMode.VR
        else if (nextX || flipYAxis) OpticalMode.HUD
        else OpticalMode.NORMAL
      copy(flipXAxis = nextX, opticalMode = nextMode)
    }
  }

  fun toggleFlipYAxis() {
    updateSettings {
      val nextY = !flipYAxis
      val nextMode =
        if (opticalMode == OpticalMode.VR) OpticalMode.VR
        else if (flipXAxis || nextY) OpticalMode.HUD
        else OpticalMode.NORMAL
      copy(flipYAxis = nextY, opticalMode = nextMode)
    }
  }

  fun setOpticalMode(mode: OpticalMode) {
    updateSettings { copy(opticalMode = mode) }
  }

  fun cycleQuickOpticalMode() {
    val s = settings.value
    when {
      s.opticalMode == OpticalMode.NORMAL ->
        selectQuickMode(OpticalMode.HUD, flipX = true, flipY = false)
      s.opticalMode == OpticalMode.HUD && s.flipXAxis && !s.flipYAxis ->
        selectQuickMode(OpticalMode.HUD, flipX = false, flipY = true)
      s.opticalMode == OpticalMode.HUD && !s.flipXAxis && s.flipYAxis ->
        selectQuickMode(OpticalMode.HUD, flipX = true, flipY = true)
      s.opticalMode == OpticalMode.HUD ->
        selectQuickMode(OpticalMode.VR, flipX = false, flipY = false)
      else ->
        selectQuickMode(OpticalMode.NORMAL, flipX = false, flipY = false)
    }
  }

  fun processCameraFrameForHands(
    imageProxy: androidx.camera.core.ImageProxy,
    isFrontCamera: Boolean,
    viewportAspectRatio: Float,
  ) {
    if (settings.value.handTrackingEnabled) {
      handTracker.processImageProxy(imageProxy, isFrontCamera, viewportAspectRatio)
    } else {
      imageProxy.close()
    }
  }

  fun updateSimulatedHand(
    active: Boolean,
    cursorX: Float,
    cursorY: Float,
    pinchAmount: Float,
    gestureOverride: XrHandGesture,
  ) {
    handTracker.updateSimulatedHand(active, cursorX, cursorY, pinchAmount, gestureOverride)
  }

  fun moveTopWindowByDelta(deltaYawDeg: Float, deltaPitchDeg: Float) {
    val topWin = _windows.value.maxByOrNull { it.zIndex } ?: return
    moveWindowAnchor(topWin.id, deltaYawDeg, deltaPitchDeg)
  }

  fun handleMiddlePinchAction(): String {
    val topWin = _windows.value.maxByOrNull { it.zIndex }
    return if (topWin != null) {
      pinWindowAtCurrentGaze(topWin.id)
      "Pinned ${topWin.title}"
    } else {
      recenterHorizon()
      "Horizon Recentered"
    }
  }

  fun updateSettings(transform: WorkspaceSettings.() -> WorkspaceSettings) {
    val updated = settings.value.transform()
    viewModelScope.launch { repository.updateSettings(updated) }
  }

  fun bringToFront(windowId: String) {
    nextZIndex += 1f
    _windows.update { list ->
      list.map { w -> if (w.id == windowId) w.copy(zIndex = nextZIndex) else w }
    }
  }

  fun moveWindowAnchor(windowId: String, deltaYawDeg: Float, deltaPitchDeg: Float) {
    _windows.update { list ->
      list.map { w ->
        if (w.id == windowId) {
          w.copy(
            yawAnchorDeg = (w.yawAnchorDeg + deltaYawDeg).coerceIn(-120f, 120f),
            pitchAnchorDeg = (w.pitchAnchorDeg + deltaPitchDeg).coerceIn(-65f, 65f),
          )
        } else {
          w
        }
      }
    }
  }

  fun cycleWindowSize(windowId: String) {
    _windows.update { list ->
      list.map { w ->
        if (w.id == windowId) {
          val presets = WindowSizePreset.entries
          val next = presets[(presets.indexOf(w.sizePreset) + 1) % presets.size]
          w.copy(sizePreset = next, customWidthDp = null, customHeightDp = null)
        } else {
          w
        }
      }
    }
  }

  fun resizeWindowFromCornerPx(
    windowId: String,
    deltaPxX: Float,
    deltaPxY: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    density: Float,
  ) {
    val curSettings = settings.value
    val curPose = pose.value
    _windows.update { list ->
      list.map { w ->
        if (w.id == windowId) {
          computeCornerResizeUpdate(
            window = w,
            deltaPxX = deltaPxX,
            deltaPxY = deltaPxY,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            density = density,
            opticalMode = curSettings.opticalMode,
            trackingActive = curSettings.spatialTrackingEnabled && curSettings.anchorMode != AnchorMode.LOCKED,
            poseTzMeters = curPose.tzMeters,
          )
        } else {
          w
        }
      }
    }
  }

  fun toggleMinimize(windowId: String) {
    _windows.update { list ->
      list.map { w -> if (w.id == windowId) w.copy(isMinimized = !w.isMinimized) else w }
    }
  }

  fun toggleContentInteraction(windowId: String) {
    _windows.update { list ->
      list.map { w ->
        if (w.id == windowId) w.copy(interactionLockedToContent = !w.interactionLockedToContent)
        else w
      }
    }
  }

  fun reloadWindow(windowId: String) {
    _windows.update { list ->
      list.map { w -> if (w.id == windowId) w.copy(reloadNonce = w.reloadNonce + 1) else w }
    }
  }

  fun updateNoteText(windowId: String, text: String) {
    _windows.update { list ->
      list.map { w -> if (w.id == windowId) w.copy(noteText = text) else w }
    }
  }

  fun closeWindow(windowId: String) {
    _windows.update { list -> list.filterNot { it.id == windowId } }
  }

  fun pinWindowAtCurrentGaze(windowId: String) {
    val currentPose = pose.value
    val tracking = settings.value.spatialTrackingEnabled
    _windows.update { list ->
      list.map { w ->
        if (w.id == windowId) {
          w.copy(
            yawAnchorDeg = if (tracking) currentPose.yawDeg else 0f,
            pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
          )
        } else {
          w
        }
      }
    }
  }

  fun refreshArtemisInstallation() {
    _installedArtemis.value = ApolloArtemisClient.detectInstalledArtemis(getApplication())
  }

  fun launchArtemisOrOpenReleases(): String {
    val ctx = getApplication<Application>()
    refreshArtemisInstallation()
    return if (ApolloArtemisClient.launchArtemisClient(ctx)) {
      val name = _installedArtemis.value?.appLabel ?: "Artemis"
      "Launching $name"
    } else {
      launchWebVncOrBrowserWindow(
        label = "Artemis Releases",
        rawUrl = ApolloArtemisClient.ARTEMIS_RELEASES_URL,
        isVncWeb = false,
        saveProfile = false,
      )
      "Artemis not installed • Opened GitHub Releases"
    }
  }

  fun launchDirectVncWindow(
    label: String,
    host: String,
    port: Int,
    password: String,
    saveProfile: Boolean,
    username: String = "",
  ) {
    viewModelScope.launch(Dispatchers.IO) {
      val (cleanHost, normalizedPort) = LocalVncBridgeServer.parseVncHostAndPort(host, port)
      val cleanUser = username.trim()
      val title = label.trim().ifBlank { "$cleanHost:$normalizedPort" }
      val url = vncBridge.buildVncBrowserUrl(cleanHost, normalizedPort, password, title, cleanUser)
      val currentPose = pose.value
      val tracking = settings.value.spatialTrackingEnabled
      nextZIndex += 1f
      val win =
        SpatialWindow(
          id = UUID.randomUUID().toString(),
          title = "TigerVNC • $title",
          kind = WindowKind.VNC_BROWSER,
          yawAnchorDeg = if (tracking) currentPose.yawDeg else 0f,
          pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
          sizePreset = WindowSizePreset.MEDIUM,
          zIndex = nextZIndex,
          browserUrl = url,
          vncMode = VncConnectionMode.DIRECT_RFB,
          vncHost = cleanHost,
          vncPort = normalizedPort,
          vncUsername = cleanUser,
          vncPassword = password,
        )
      _windows.update { it + win }
      if (saveProfile) {
        repository.saveProfile(
          VncProfile(
            id = "rfb_${cleanHost}_$normalizedPort",
            label = title,
            mode = VncConnectionMode.DIRECT_RFB,
            host = cleanHost,
            port = normalizedPort,
            username = cleanUser,
          )
        )
      }
    }
  }

  fun launchApolloArtemisWindow(
    label: String,
    host: String,
    httpPort: Int = 47989,
    webPort: Int = 47990,
    adminUser: String = "",
    adminPass: String = "",
    saveProfile: Boolean = true,
  ) {
    viewModelScope.launch(Dispatchers.IO) {
      val cleanHost = host.trim()
      val title = label.trim().ifBlank { cleanHost }
      val winId = UUID.randomUUID().toString()
      val currentPose = pose.value
      val tracking = settings.value.spatialTrackingEnabled
      nextZIndex += 1f
      val win =
        SpatialWindow(
          id = winId,
          title = "Apollo • $title",
          kind = WindowKind.APOLLO_ARTEMIS,
          yawAnchorDeg = if (tracking) currentPose.yawDeg else 0f,
          pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
          depthMeters = 1.40f,
          sizePreset = WindowSizePreset.MEDIUM,
          zIndex = nextZIndex,
          vncMode = VncConnectionMode.APOLLO_ARTEMIS,
          vncHost = cleanHost,
          vncUsername = adminUser.trim(),
          vncPassword = adminPass,
          apolloHttpPort = httpPort,
          apolloWebPort = webPort,
          allowSelfSignedLanSsl = true,
        )
      _windows.update { it + win }
      if (saveProfile) {
        repository.saveProfile(
          VncProfile(
            id = "apollo_${cleanHost}_$webPort",
            label = "Apollo • $title",
            mode = VncConnectionMode.APOLLO_ARTEMIS,
            host = cleanHost,
            port = httpPort,
            username = adminUser.trim(),
            apolloWebPort = webPort,
          )
        )
      }
      refreshApolloStatus(winId, adminUser.trim(), adminPass)
    }
  }

  fun launchApolloWebUiWindow(
    label: String,
    host: String,
    webPort: Int = 47990,
    adminUser: String = "",
    adminPass: String = "",
    saveProfile: Boolean = false,
  ) {
    viewModelScope.launch {
      val cleanHost = host.trim()
      val webUrl = ApolloArtemisClient.buildApolloWebUiUrl(cleanHost, webPort)
      val title = label.trim().ifBlank { "$cleanHost:$webPort" }
      val currentPose = pose.value
      val tracking = settings.value.spatialTrackingEnabled
      nextZIndex += 1f
      val win =
        SpatialWindow(
          id = UUID.randomUUID().toString(),
          title = "Apollo Web • $title",
          kind = WindowKind.WEB_BROWSER,
          yawAnchorDeg = if (tracking) currentPose.yawDeg else 0f,
          pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
          sizePreset = WindowSizePreset.LARGE,
          zIndex = nextZIndex,
          browserUrl = webUrl,
          vncMode = VncConnectionMode.WEB_NOVNC_URL,
          vncHost = cleanHost,
          vncUsername = adminUser.trim(),
          vncPassword = adminPass,
          apolloWebPort = webPort,
          allowSelfSignedLanSsl = true,
        )
      _windows.update { it + win }
      if (saveProfile) {
        repository.saveProfile(
          VncProfile(
            id = "apolloweb_${cleanHost}_$webPort",
            label = "Apollo Web • $title",
            mode = VncConnectionMode.WEB_NOVNC_URL,
            host = cleanHost,
            webUrl = webUrl,
            apolloWebPort = webPort,
          )
        )
      }
    }
  }

  fun refreshApolloStatus(
    windowId: String,
    adminUser: String = "",
    adminPass: String = "",
  ) {
    val win = _windows.value.firstOrNull { it.id == windowId } ?: return
    val user = adminUser.ifBlank { win.vncUsername }
    val pass = adminPass.ifBlank { win.vncPassword }
    _apolloStatuses.update { map ->
      val prev = map[windowId] ?: ApolloServerStatus(host = win.vncHost, webPort = win.apolloWebPort)
      map + (windowId to prev.copy(isChecking = true, errorMessage = null))
    }
    viewModelScope.launch(Dispatchers.IO) {
      val status =
        ApolloArtemisClient.probeApolloHost(
          host = win.vncHost,
          httpPort = win.apolloHttpPort,
          webPort = win.apolloWebPort,
          adminUser = user,
          adminPass = pass,
          identity = apolloIdentity,
        )
      _apolloStatuses.update { map ->
        val prevMsg = map[windowId]?.lastPinMessage
        map + (windowId to status.copy(lastPinMessage = prevMsg))
      }
    }
  }

  fun pairApolloWithPrismAR(
    windowId: String,
    clientName: String = "PrismAR",
  ) {
    val win = _windows.value.firstOrNull { it.id == windowId } ?: return
    val cachedStatus = _apolloStatuses.value[windowId]

    _apolloStatuses.update { map ->
      val prev = map[windowId] ?: ApolloServerStatus(host = win.vncHost, webPort = win.apolloWebPort)
      map + (windowId to prev.copy(isPairing = true, lastPinMessage = "Starting GameStream pairing…"))
    }

    viewModelScope.launch(Dispatchers.IO) {
      val probed =
        if (cachedStatus == null || !cachedStatus.online) {
          ApolloArtemisClient.probeApolloHost(
            host = win.vncHost,
            httpPort = win.apolloHttpPort,
            webPort = win.apolloWebPort,
            adminUser = win.vncUsername,
            adminPass = win.vncPassword,
            identity = apolloIdentity,
          )
        } else {
          cachedStatus
        }

      // Upgrade legacy certs (generated before KeyUsage + ExtendedKeyUsage were emitted) when not paired
      val activeIdentity =
        if (!apolloIdentity.hasClientAuthExtensions && probed.pairStatus != true) {
          ApolloCertIdentity.resetIdentity(getApplication()).also { apolloIdentity = it }
        } else {
          apolloIdentity
        }

      val httpsPort =
        if (probed.online && probed.httpsPort > 0) probed.httpsPort
        else (win.apolloHttpPort - 5).coerceAtLeast(1)

      val (ok, message) =
        ApolloArtemisClient.pairWithApollo(
          identity = activeIdentity,
          host = win.vncHost,
          httpPort = win.apolloHttpPort,
          httpsPort = httpsPort,
          webPort = win.apolloWebPort,
          clientName = clientName.ifBlank { "PrismAR" },
          adminUser = win.vncUsername,
          adminPass = win.vncPassword,
          onPinReady = { pin ->
            _apolloStatuses.update { map ->
              val prev = map[windowId] ?: ApolloServerStatus(host = win.vncHost, webPort = win.apolloWebPort)
              map + (windowId to prev.copy(isPairing = true, pairingPinPrompt = pin))
            }
          },
        )
      _apolloStatuses.update { map ->
        val prev = map[windowId] ?: ApolloServerStatus(host = win.vncHost, webPort = win.apolloWebPort)
        map +
          (windowId to
            prev.copy(
              isPairing = false,
              pairingPinPrompt = null,
              lastPinMessage = message,
              pairStatus = if (ok) true else prev.pairStatus,
            ))
      }
      if (ok) {
        refreshApolloStatus(windowId)
      }
    }
  }

  fun launchApolloStreamWindow(
    sourceWindowId: String,
    appEntry: ApolloAppEntry,
  ) {
    val win = _windows.value.firstOrNull { it.id == sourceWindowId } ?: return
    val status = _apolloStatuses.value[sourceWindowId]
    val httpsPort = status?.httpsPort ?: (win.apolloHttpPort - 5).coerceAtLeast(1)
    val currentPose = pose.value
    val tracking = settings.value.spatialTrackingEnabled
    nextZIndex += 1f
    val streamWin =
      SpatialWindow(
        id = UUID.randomUUID().toString(),
        title = "Apollo Stream • ${appEntry.title}",
        kind = WindowKind.APOLLO_STREAM,
        yawAnchorDeg = if (tracking) currentPose.yawDeg else 0f,
        pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
        depthMeters = 1.50f,
        sizePreset = WindowSizePreset.LARGE,
        zIndex = nextZIndex,
        vncMode = VncConnectionMode.APOLLO_ARTEMIS,
        vncHost = win.vncHost,
        vncUsername = win.vncUsername,
        vncPassword = win.vncPassword,
        apolloHttpPort = win.apolloHttpPort,
        apolloWebPort = win.apolloWebPort,
        apolloHttpsPort = httpsPort,
        apolloAppId = appEntry.id,
        apolloAppTitle = appEntry.title,
        apolloStreamWidth = 1280,
        apolloStreamHeight = 720,
        apolloStreamFps = 60,
        allowSelfSignedLanSsl = true,
      )
    _windows.update { it + streamWin }
  }

  fun submitApolloPin(
    windowId: String,
    pin: String,
    clientName: String,
    adminUser: String,
    adminPass: String,
  ) {
    val win = _windows.value.firstOrNull { it.id == windowId } ?: return
    val user = adminUser.ifBlank { win.vncUsername }
    val pass = adminPass.ifBlank { win.vncPassword }
    viewModelScope.launch(Dispatchers.IO) {
      val (_, message) =
        ApolloArtemisClient.submitPairingPin(
          host = win.vncHost,
          webPort = win.apolloWebPort,
          pin = pin,
          clientName = clientName,
          adminUser = user,
          adminPass = pass,
        )
      _apolloStatuses.update { map ->
        val prev = map[windowId] ?: ApolloServerStatus(host = win.vncHost, webPort = win.apolloWebPort)
        map + (windowId to prev.copy(lastPinMessage = message))
      }
      refreshApolloStatus(windowId, user, pass)
    }
  }

  fun launchWebVncOrBrowserWindow(
    label: String,
    rawUrl: String,
    isVncWeb: Boolean,
    saveProfile: Boolean,
  ) {
    viewModelScope.launch {
      val trimmed = rawUrl.trim()
      val normalizedUrl =
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
          trimmed
        } else {
          "http://$trimmed"
        }
      val title = label.trim().ifBlank { normalizedUrl.removePrefix("https://").removePrefix("http://").take(26) }
      val currentPose = pose.value
      val tracking = settings.value.spatialTrackingEnabled
      nextZIndex += 1f
      val hostFromUrl = runCatching { java.net.URI(normalizedUrl).host.orEmpty() }.getOrDefault("")
      val win =
        SpatialWindow(
          id = UUID.randomUUID().toString(),
          title = if (isVncWeb) "Web VNC • $title" else "Browser • $title",
          kind = if (isVncWeb) WindowKind.VNC_BROWSER else WindowKind.WEB_BROWSER,
          yawAnchorDeg = if (tracking) currentPose.yawDeg else 0f,
          pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
          sizePreset = WindowSizePreset.MEDIUM,
          zIndex = nextZIndex,
          browserUrl = normalizedUrl,
          vncMode = VncConnectionMode.WEB_NOVNC_URL,
          vncHost = hostFromUrl,
          allowSelfSignedLanSsl = ApolloArtemisClient.isPrivateOrLanHost(hostFromUrl),
        )
      _windows.update { it + win }
      if (saveProfile) {
        repository.saveProfile(
          VncProfile(
            id = "web_${normalizedUrl.hashCode()}",
            label = title,
            mode = VncConnectionMode.WEB_NOVNC_URL,
            webUrl = normalizedUrl,
          )
        )
      }
    }
  }

  fun launchWebRtcStreamWindow(
    label: String,
    signalingUrl: String,
    signalingMode: WebRtcSignalingMode,
    stunUrl: String,
    turnUrl: String,
    turnUser: String,
    turnPass: String,
    authToken: String,
    preferredCodec: String,
    forceRelay: Boolean,
    createOfferOnConnect: Boolean,
    allowSelfSignedLanTls: Boolean,
    saveProfile: Boolean,
  ) {
    viewModelScope.launch(Dispatchers.IO) {
      val cleanUrl = signalingUrl.trim()
      val hostFromUrl =
        runCatching { java.net.URI(cleanUrl).host.orEmpty() }
          .getOrDefault("")
          .ifBlank { cleanUrl.substringBefore(':').substringBefore('/') }
      val titleLabel =
        label.trim().ifBlank {
          when (signalingMode) {
            WebRtcSignalingMode.MANUAL_SDP -> "P2P Manual SDP"
            else -> hostFromUrl.ifBlank { "WebRTC Stream" }
          }
        }
      val currentPose = pose.value
      val tracking = settings.value.spatialTrackingEnabled
      nextZIndex += 1f
      val win =
        SpatialWindow(
          id = UUID.randomUUID().toString(),
          title = "WebRTC • $titleLabel",
          kind = WindowKind.WEBRTC_STREAM,
          yawAnchorDeg = if (tracking) currentPose.yawDeg else 0f,
          pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
          depthMeters = 1.50f,
          sizePreset = WindowSizePreset.LARGE,
          zIndex = nextZIndex,
          browserUrl = cleanUrl,
          vncMode = VncConnectionMode.WEBRTC_STREAM,
          vncHost = hostFromUrl,
          webrtcSignalingMode = signalingMode,
          webrtcStunUrl = stunUrl.trim().ifBlank { "stun:stun.l.google.com:19302" },
          webrtcTurnUrl = turnUrl.trim(),
          webrtcTurnUser = turnUser.trim(),
          webrtcTurnPass = turnPass,
          webrtcAuthToken = authToken.trim(),
          webrtcCodec = preferredCodec.ifBlank { "H264" },
          webrtcForceRelay = forceRelay,
          webrtcCreateOffer = createOfferOnConnect,
          allowSelfSignedLanSsl = allowSelfSignedLanTls || ApolloArtemisClient.isPrivateOrLanHost(hostFromUrl),
        )
      _windows.update { it + win }
      if (saveProfile) {
        repository.saveProfile(
          VncProfile(
            id = "rtc_${signalingMode.name}_${cleanUrl.hashCode()}",
            label = titleLabel,
            mode = VncConnectionMode.WEBRTC_STREAM,
            host = hostFromUrl,
            webUrl = cleanUrl,
            webrtcSignalingMode = signalingMode,
            webrtcStunUrl = win.webrtcStunUrl,
            webrtcTurnUrl = win.webrtcTurnUrl,
            webrtcTurnUser = win.webrtcTurnUser,
            webrtcTurnPass = win.webrtcTurnPass,
            webrtcCodec = win.webrtcCodec,
            webrtcForceRelay = win.webrtcForceRelay,
            webrtcCreateOffer = win.webrtcCreateOffer,
          )
        )
      }
    }
  }

  fun launchLocalDemoVncWindow() {
    viewModelScope.launch(Dispatchers.IO) {
      val demoPort = demoRfbServer.start()
      val url =
        vncBridge.buildVncBrowserUrl(
          host = "127.0.0.1",
          targetPort = demoPort,
          password = "",
          label = "Local RFB Workstation",
        )
      val currentPose = pose.value
      val tracking = settings.value.spatialTrackingEnabled
      nextZIndex += 1f
      val win =
        SpatialWindow(
          id = UUID.randomUUID().toString(),
          title = "VNC Browser • Local RFB",
          kind = WindowKind.VNC_BROWSER,
          yawAnchorDeg = if (tracking) currentPose.yawDeg else 0f,
          pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
          sizePreset = WindowSizePreset.MEDIUM,
          zIndex = nextZIndex,
          browserUrl = url,
          vncMode = VncConnectionMode.LOCAL_DEMO_RFB,
          vncHost = "127.0.0.1",
          vncPort = demoPort,
        )
      _windows.update { it + win }
    }
  }

  fun launchWidgetWindow(kind: WindowKind) {
    if (kind == WindowKind.ORACLE_BRIEFING || kind == WindowKind.ORACLE_SCAN) {
      openOrFocusOracleWindow(kind)
      return
    }
    val currentPose = pose.value
    val tracking = settings.value.spatialTrackingEnabled
    nextZIndex += 1f
    val win =
      SpatialWindow(
        id = UUID.randomUUID().toString(),
        title = if (kind == WindowKind.HUD_TELEMETRY) "HUD Telemetry" else "Spatial Notes",
        kind = kind,
        yawAnchorDeg = if (tracking) currentPose.yawDeg else 0f,
        pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
        sizePreset = WindowSizePreset.COMPACT,
        zIndex = nextZIndex,
      )
    _windows.update { it + win }
  }

  fun toggleStealthMode(enabled: Boolean? = null) {
    updateSettings {
      copy(stealthModeEnabled = enabled ?: !stealthModeEnabled)
    }
  }

  fun confirmBriefingSync() {
    _briefingConfirmed.value = true
  }

  fun openOrFocusOracleWindow(
    kind: WindowKind,
    initialPrompt: String? = null,
  ) {
    require(kind == WindowKind.ORACLE_BRIEFING || kind == WindowKind.ORACLE_SCAN)
    val existing = _windows.value.firstOrNull { it.kind == kind }
    if (existing != null) {
      nextZIndex += 1f
      _windows.update { list ->
        list.map { w ->
          if (w.id == existing.id) w.copy(isMinimized = false, zIndex = nextZIndex)
          else w
        }
      }
    } else {
      val currentPose = pose.value
      val tracking = settings.value.spatialTrackingEnabled
      nextZIndex += 1f
      val win =
        SpatialWindow(
          id = UUID.randomUUID().toString(),
          title =
            if (kind == WindowKind.ORACLE_BRIEFING) "Oracle • Briefing Hub"
            else "Oracle • Detective Scan",
          kind = kind,
          yawAnchorDeg = if (tracking) currentPose.yawDeg else 0f,
          pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
          depthMeters = 1.40f,
          sizePreset = WindowSizePreset.LARGE,
          zIndex = nextZIndex,
        )
      _windows.update { it + win }
    }

    if (!initialPrompt.isNullOrBlank() && kind == WindowKind.ORACLE_SCAN) {
      sendOracleMessage(prompt = initialPrompt)
    }
  }

  fun sendOracleMessage(
    prompt: String,
    attachmentBitmap: Bitmap? = null,
    attachmentLabel: String? = null,
    attachmentSizeLabel: String? = null,
  ) {
    val cleanPrompt = prompt.trim()
    if (cleanPrompt.isBlank() && attachmentBitmap == null) return

    activeOracleJob?.cancel()
    val timestamp = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    val userMessage =
      OracleChatMessage(
        id = UUID.randomUUID().toString(),
        role = OracleMessageRole.USER,
        timestampText = timestamp,
        text = cleanPrompt.ifBlank { "Run Detective Scan on attached optical frame." },
        imageBitmap = attachmentBitmap,
        imageLabel = attachmentLabel,
        imageSizeLabel = attachmentSizeLabel,
      )
    val assistantId = UUID.randomUUID().toString()
    val placeholder =
      OracleChatMessage(
        id = assistantId,
        role = OracleMessageRole.ORACLE,
        timestampText = timestamp,
        text = "",
        isStreaming = true,
      )

    _oracleMessages.update { it + userMessage + placeholder }
    _oracleUiState.value = OracleUiState.Loading

    val workspaceContext = buildOracleWorkspaceContext()
    activeOracleJob =
      viewModelScope.launch {
        try {
          if (attachmentBitmap != null) {
            val analysis =
              oracleRepo.runDetectiveScan(
                bitmap = attachmentBitmap,
                prompt = cleanPrompt,
                workspaceContext = workspaceContext,
              )
            _oracleMessages.update { list ->
              list.map { msg ->
                if (msg.id == assistantId) {
                  msg.copy(
                    text = analysis.summary,
                    analysis = analysis,
                    isStreaming = false,
                    errorMessage = null,
                  )
                } else {
                  msg
                }
              }
            }
            oracleChatHistory += content("user") { text(userMessage.text) }
            oracleChatHistory +=
              content("model") {
                text("Detective Scan [${analysis.subjectTitle}, ${analysis.confidencePercent}% match]: ${analysis.summary}")
              }
            _oracleUiState.value = OracleUiState.Success
          } else {
            val reply =
              oracleRepo.streamChatTurn(
                history = oracleChatHistory.toList(),
                prompt = cleanPrompt,
                workspaceContext = workspaceContext,
                onDelta = { accumulated ->
                  _oracleUiState.value = OracleUiState.Streaming(accumulated)
                  _oracleMessages.update { list ->
                    list.map { msg ->
                      if (msg.id == assistantId) msg.copy(text = accumulated, isStreaming = true)
                      else msg
                    }
                  }
                },
              )
            if (reply.isBlank()) {
              throw IllegalStateException("Oracle returned an empty response.")
            }
            _oracleMessages.update { list ->
              list.map { msg ->
                if (msg.id == assistantId) msg.copy(text = reply, isStreaming = false, errorMessage = null)
                else msg
              }
            }
            oracleChatHistory += content("user") { text(cleanPrompt) }
            oracleChatHistory += content("model") { text(reply) }
            _oracleUiState.value = OracleUiState.Success
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          val friendly = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Oracle link failed."
          _oracleMessages.update { list ->
            list.map { msg ->
              if (msg.id == assistantId) {
                msg.copy(isStreaming = false, errorMessage = friendly)
              } else {
                msg
              }
            }
          }
          _oracleUiState.value = OracleUiState.Error(friendly)
        }
      }
  }

  fun clearOracleSession() {
    activeOracleJob?.cancel()
    oracleChatHistory.clear()
    _oracleMessages.value = emptyList()
    _oracleUiState.value = OracleUiState.Idle
  }

  fun logAnalysisToSpatialNotes(analysis: DetectiveScanAnalysis) {
    val specsBlock =
      if (analysis.specs.isEmpty()) ""
      else "\n" + analysis.specs.joinToString("\n") { "${it.label}: ${it.value}" }
    val report =
      buildString {
        append("CASE LOG // ${analysis.subjectTitle}\n")
        append("MATCH: ${analysis.confidencePercent}%")
        append(specsBlock)
        append("\n\n${analysis.summary}")
      }

    val existingNote = _windows.value.firstOrNull { it.kind == WindowKind.SPATIAL_NOTES }
    if (existingNote != null) {
      nextZIndex += 1f
      _windows.update { list ->
        list.map { w ->
          if (w.id == existingNote.id) {
            w.copy(noteText = report, isMinimized = false, zIndex = nextZIndex)
          } else {
            w
          }
        }
      }
    } else {
      val currentPose = pose.value
      val tracking = settings.value.spatialTrackingEnabled
      nextZIndex += 1f
      val win =
        SpatialWindow(
          id = UUID.randomUUID().toString(),
          title = "Case Log • ${analysis.subjectTitle}",
          kind = WindowKind.SPATIAL_NOTES,
          yawAnchorDeg = if (tracking) (currentPose.yawDeg + 12f).coerceIn(-60f, 60f) else 12f,
          pitchAnchorDeg = if (tracking) currentPose.pitchDeg else 0f,
          sizePreset = WindowSizePreset.MEDIUM,
          zIndex = nextZIndex,
          noteText = report,
        )
      _windows.update { it + win }
    }
  }

  fun updateVoiceLiveTranscript(text: String) {
    _voiceTranscript.value = text
  }

  fun executeVoiceCommandInput(
    rawText: String,
    onOpenLauncher: () -> Unit = {},
    onToggleChrome: () -> Unit = {},
  ) {
    val trimmed = rawText.trim()
    if (trimmed.isEmpty()) return
    _voiceTranscript.value = trimmed
    val commands = OracleAiRepository.parseVoiceDirectives(trimmed)
    val directiveItems = mutableListOf<VoiceDirectiveItem>()

    commands.forEach { cmd ->
      when (cmd) {
        is ParsedVoiceCommand.ToggleStealth -> {
          toggleStealthMode(cmd.enable)
          directiveItems +=
            VoiceDirectiveItem(
              id = UUID.randomUUID().toString(),
              label = "Stealth Protocol",
              statusText = if (cmd.enable) "ACTIVE" else "STANDBY",
              status = if (cmd.enable) VoiceDirectiveStatus.ACTIVE else VoiceDirectiveStatus.COMPLETE,
            )
        }
        ParsedVoiceCommand.RecenterHorizon -> {
          recenterHorizon()
          directiveItems +=
            VoiceDirectiveItem(
              id = UUID.randomUUID().toString(),
              label = "6DoF Horizon Zero",
              statusText = "CALIBRATED",
              status = VoiceDirectiveStatus.COMPLETE,
            )
        }
        ParsedVoiceCommand.AnchorAllHere -> {
          anchorAllWindowsHere()
          directiveItems +=
            VoiceDirectiveItem(
              id = UUID.randomUUID().toString(),
              label = "Spatial Anchors",
              statusText = "${_windows.value.size} LOCKED",
              status = VoiceDirectiveStatus.COMPLETE,
            )
        }
        is ParsedVoiceCommand.SetOpticalPreset -> {
          when (cmd.preset) {
            "X" -> selectQuickMode(OpticalMode.HUD, flipX = true, flipY = false)
            "Y" -> selectQuickMode(OpticalMode.HUD, flipX = false, flipY = true)
            "BOTH" -> selectQuickMode(OpticalMode.HUD, flipX = true, flipY = true)
            "VR" -> setOpticalMode(OpticalMode.VR)
            else -> selectQuickMode(OpticalMode.NORMAL, flipX = false, flipY = false)
          }
          directiveItems +=
            VoiceDirectiveItem(
              id = UUID.randomUUID().toString(),
              label = "Optical Reflection",
              statusText = cmd.preset,
              status = VoiceDirectiveStatus.ACTIVE,
            )
        }
        ParsedVoiceCommand.OpenBriefing -> {
          openOrFocusOracleWindow(WindowKind.ORACLE_BRIEFING)
          directiveItems +=
            VoiceDirectiveItem(
              id = UUID.randomUUID().toString(),
              label = "Briefing Hub",
              statusText = "OPENED",
              status = VoiceDirectiveStatus.ACTIVE,
            )
        }
        ParsedVoiceCommand.OpenDetectiveScan -> {
          openOrFocusOracleWindow(WindowKind.ORACLE_SCAN)
          directiveItems +=
            VoiceDirectiveItem(
              id = UUID.randomUUID().toString(),
              label = "Detective Scan",
              statusText = "READY",
              status = VoiceDirectiveStatus.ACTIVE,
            )
        }
        ParsedVoiceCommand.OpenLauncher -> {
          onOpenLauncher()
          directiveItems +=
            VoiceDirectiveItem(
              id = UUID.randomUUID().toString(),
              label = "Stream Studio",
              statusText = "OPENED",
              status = VoiceDirectiveStatus.COMPLETE,
            )
        }
        ParsedVoiceCommand.ToggleChrome -> {
          onToggleChrome()
          directiveItems +=
            VoiceDirectiveItem(
              id = UUID.randomUUID().toString(),
              label = "HUD Controls",
              statusText = "TOGGLED",
              status = VoiceDirectiveStatus.COMPLETE,
            )
        }
        is ParsedVoiceCommand.AskOracle -> {
          openOrFocusOracleWindow(WindowKind.ORACLE_SCAN, initialPrompt = cmd.query)
          directiveItems +=
            VoiceDirectiveItem(
              id = UUID.randomUUID().toString(),
              label = "Oracle Query",
              statusText = "QUEUED",
              status = VoiceDirectiveStatus.QUEUED,
            )
        }
      }
    }
    _voiceDirectives.value = directiveItems
  }

  private fun buildOracleWorkspaceContext(): String {
    val s = settings.value
    val p = pose.value
    val wins = _windows.value
    val titles = wins.joinToString(", ") { it.title }.ifBlank { "none" }
    return String.format(
      Locale.US,
      "Optical=%s (flipX=%s, flipY=%s), Stealth=%s, Pose(yaw=%.1f°, pitch=%.1f°, 6DoF=%s), OpenWindows(%d)=[%s]",
      s.opticalMode.label,
      s.flipXAxis,
      s.flipYAxis,
      s.stealthModeEnabled,
      p.yawDeg,
      p.pitchDeg,
      p.has6DofAccel,
      wins.size,
      titles,
    )
  }

  fun openSavedProfile(profile: VncProfile) {
    when (profile.mode) {
      VncConnectionMode.DIRECT_RFB ->
        launchDirectVncWindow(
          label = profile.label,
          host = profile.host,
          port = profile.port,
          password = "",
          saveProfile = false,
          username = profile.username,
        )
      VncConnectionMode.APOLLO_ARTEMIS ->
        launchApolloArtemisWindow(
          label = profile.label,
          host = profile.host,
          httpPort = if (profile.port > 0) profile.port else 47989,
          webPort = if (profile.apolloWebPort > 0) profile.apolloWebPort else 47990,
          adminUser = profile.username,
          adminPass = "",
          saveProfile = false,
        )
      VncConnectionMode.WEB_NOVNC_URL ->
        launchWebVncOrBrowserWindow(profile.label, profile.webUrl, isVncWeb = true, saveProfile = false)
      VncConnectionMode.LOCAL_DEMO_RFB -> launchLocalDemoVncWindow()
      VncConnectionMode.WEBRTC_STREAM ->
        launchWebRtcStreamWindow(
          label = profile.label,
          signalingUrl = profile.webUrl,
          signalingMode = profile.webrtcSignalingMode,
          stunUrl = profile.webrtcStunUrl,
          turnUrl = profile.webrtcTurnUrl,
          turnUser = profile.webrtcTurnUser,
          turnPass = profile.webrtcTurnPass,
          authToken = "",
          preferredCodec = profile.webrtcCodec,
          forceRelay = profile.webrtcForceRelay,
          createOfferOnConnect = profile.webrtcCreateOffer,
          allowSelfSignedLanTls = true,
          saveProfile = false,
        )
    }
  }

  fun deleteSavedProfile(profileId: String) {
    viewModelScope.launch { repository.deleteProfile(profileId) }
  }

  override fun onCleared() {
    super.onCleared()
    sensorTracker.stop()
    handTracker.close()
    vncBridge.stop()
    demoRfbServer.stop()
  }

  private fun normalizeDeltaDeg(deg: Float): Float {
    var d = deg % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return d
  }

  companion object {
    /**
     * Resizes a spatial window from its bottom-right corner by [deltaPxX], [deltaPxY]
     * while adjusting the window's center anchor by half of the applied change so the
     * top-left corner remains stationary and the bottom-right corner follows the cursor 1:1.
     */
    fun computeCornerResizeUpdate(
      window: SpatialWindow,
      deltaPxX: Float,
      deltaPxY: Float,
      viewportWidthPx: Float,
      viewportHeightPx: Float,
      density: Float,
      opticalMode: OpticalMode,
      trackingActive: Boolean,
      poseTzMeters: Float,
    ): SpatialWindow {
      val safeDensity = density.coerceAtLeast(1f)
      val stageScale =
        if (opticalMode == OpticalMode.VR) SpatialStageMetrics.VR_STAGE_SCALE
        else SpatialStageMetrics.AR_STAGE_SCALE
      val baseDepth = window.depthMeters.coerceIn(0.6f, 3.0f)
      val effectiveDepth =
        if (trackingActive) (baseDepth - poseTzMeters).coerceIn(0.45f, 3.2f) else baseDepth
      val depthScale =
        if (trackingActive) (baseDepth / effectiveDepth).coerceIn(0.70f, 1.50f) else 1f
      val pxScale = stageScale * depthScale * safeDensity

      val curWidthDp = window.customWidthDp ?: window.sizePreset.widthDp
      val curHeightDp = window.customHeightDp ?: window.sizePreset.heightDp
      val newWidthDp =
        (curWidthDp + deltaPxX / pxScale).coerceIn(
          SpatialStageMetrics.MIN_WINDOW_WIDTH_DP,
          SpatialStageMetrics.MAX_WINDOW_WIDTH_DP,
        )
      val newHeightDp =
        (curHeightDp + deltaPxY / pxScale).coerceIn(
          SpatialStageMetrics.MIN_WINDOW_HEIGHT_DP,
          SpatialStageMetrics.MAX_WINDOW_HEIGHT_DP,
        )

      val appliedPxW = (newWidthDp - curWidthDp) * pxScale
      val appliedPxH = (newHeightDp - curHeightDp) * pxScale
      val pxPerDegX = (viewportWidthPx / SpatialStageMetrics.FOV_H_DEG).coerceAtLeast(6f)
      val pxPerDegY = (viewportHeightPx / SpatialStageMetrics.FOV_V_DEG).coerceAtLeast(6f)

      val dYawDeg = (appliedPxW * 0.5f) / pxPerDegX
      val dPitchDeg = -(appliedPxH * 0.5f) / pxPerDegY

      return window.copy(
        customWidthDp = newWidthDp,
        customHeightDp = newHeightDp,
        yawAnchorDeg = (window.yawAnchorDeg + dYawDeg).coerceIn(-120f, 120f),
        pitchAnchorDeg = (window.pitchAnchorDeg + dPitchDeg).coerceIn(-65f, 65f),
      )
    }
  }
}
