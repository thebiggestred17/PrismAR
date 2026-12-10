package com.example.hand

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.example.model.HandPoint
import com.example.model.SpatialStageMetrics
import com.example.model.XrHandGesture
import com.example.model.XrHandState
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

sealed interface XrGestureEvent {
  data class PointerDown(val normX: Float, val normY: Float) : XrGestureEvent
  data class PointerMove(val normX: Float, val normY: Float) : XrGestureEvent
  data class PointerUp(val normX: Float, val normY: Float) : XrGestureEvent
  data class MiddlePinch(val normX: Float, val normY: Float) : XrGestureEvent
  data class FistMove(val deltaNormX: Float, val deltaNormY: Float) : XrGestureEvent
  data class OpenPalmMenu(val normX: Float, val normY: Float) : XrGestureEvent
}

class XrHandTracker(private val context: Context) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  private val _handState = MutableStateFlow(XrHandState())
  val handState: StateFlow<XrHandState> = _handState.asStateFlow()

  private val _events = MutableSharedFlow<XrGestureEvent>(extraBufferCapacity = 32)
  val events: SharedFlow<XrGestureEvent> = _events.asSharedFlow()

  @Volatile
  private var handLandmarker: HandLandmarker? = null

  private val isDetecting = AtomicBoolean(false)
  private var lastResultTimeMs = 0L
  private var lastSubmittedTimestampMs = 0L
  private var inFlightStartMs = 0L
  private var pendingConfirmFrames = 0

  // Frame aspect ratio context for FILL_CENTER coordinate mapping
  @Volatile
  private var lastFrameAspect = 4f / 3f

  @Volatile
  private var lastViewAspect = 9f / 16f

  // Smoothing & Gesture state
  private var smoothCursorX = 0.5f
  private var smoothCursorY = 0.5f
  private var hasSmoothCursor = false

  private var isPinched = false
  private var pinchStartTimeMs = 0L
  private var lastPinchReleaseMs = 0L
  private var isMiddlePinched = false
  private var middlePinchCooldownUntilMs = 0L

  private var palmHoldStartMs = 0L
  private var palmMenuTriggeredForHold = false

  private var prevFistX = 0f
  private var prevFistY = 0f
  private var wasFist = false

  private var clickPulseCounter = 0

  @Volatile
  private var simulatorActive = false

  init {
    scope.launch(Dispatchers.IO) {
      initLandmarker()
    }
  }

  private fun initLandmarker() {
    runCatching {
        val baseOptions =
          BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .build()

        val options =
          HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.58f)
            .setMinHandPresenceConfidence(0.56f)
            .setMinTrackingConfidence(0.54f)
            .setResultListener { result, _ ->
              isDetecting.set(false)
              handleLandmarkerResult(result)
            }
            .setErrorListener { error ->
              isDetecting.set(false)
              _handState.value =
                _handState.value.copy(
                  errorMessage = error.message ?: "Hand tracker error",
                )
            }
            .build()

        handLandmarker = HandLandmarker.createFromOptions(context, options)
        _handState.value = _handState.value.copy(modelReady = true, errorMessage = null)
      }
      .onFailure { err ->
        _handState.value =
          _handState.value.copy(
            modelReady = false,
            errorMessage = err.message ?: "Hand model unavailable",
          )
      }
  }

  fun processImageProxy(
    imageProxy: ImageProxy,
    isFrontCamera: Boolean,
    viewportAspectRatio: Float,
  ) {
    val landmarker = handLandmarker
    val nowUptime = SystemClock.uptimeMillis()
    if (isDetecting.get() && inFlightStartMs > 0L && nowUptime - inFlightStartMs > 900L) {
      isDetecting.set(false)
    }
    if (landmarker == null || simulatorActive || !isDetecting.compareAndSet(false, true)) {
      imageProxy.close()
      return
    }
    inFlightStartMs = nowUptime

    try {
      lastViewAspect = viewportAspectRatio.coerceIn(0.25f, 4f)
      val bitmap = imageProxy.toBitmap()
      val rotation = imageProxy.imageInfo.rotationDegrees

      val matrix = Matrix().apply {
        if (rotation != 0) {
          postRotate(rotation.toFloat())
        }
        if (isFrontCamera) {
          postScale(-1f, 1f)
        }
      }

      val orientedBitmap =
        if (rotation != 0 || isFrontCamera) {
          Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } else {
          bitmap
        }

      lastFrameAspect = orientedBitmap.width.toFloat() / orientedBitmap.height.coerceAtLeast(1).toFloat()
      val mpImage = BitmapImageBuilder(orientedBitmap).build()
      val ts = maxOf(SystemClock.uptimeMillis(), lastSubmittedTimestampMs + 1L)
      lastSubmittedTimestampMs = ts
      landmarker.detectAsync(mpImage, ts)
    } catch (_: Throwable) {
      isDetecting.set(false)
    } finally {
      imageProxy.close()
    }
  }

  private fun handleLandmarkerResult(result: HandLandmarkerResult) {
    if (simulatorActive) return
    val now = SystemClock.uptimeMillis()
    val hands = result.landmarks()
    if (hands.isEmpty()) {
      pendingConfirmFrames = 0
      // Grace period of 150ms before dropping hand & releasing active pinch
      if (now - lastResultTimeMs > 150L && _handState.value.isTracked) {
        clearActiveHand(now)
      }
      return
    }

    val rawLandmarks = hands.first()
    if (rawLandmarks.size < 21) {
      pendingConfirmFrames = 0
      return
    }

    val rawPoints = rawLandmarks.map { lm -> HandPoint(lm.x(), lm.y(), lm.z()) }
    val handednessCategory = result.handednesses().firstOrNull()?.firstOrNull()
    val handednessLabel = handednessCategory?.categoryName() ?: "Right"
    val handednessScore = handednessCategory?.score() ?: 1f

    val mapped =
      rawPoints.map { lm ->
        mapFramePoint(
          fx = lm.x,
          fy = lm.y,
          fz = lm.z,
          frameAspect = lastFrameAspect,
          viewAspect = lastViewAspect,
        )
      }

    if (!isPlausibleHand(rawPoints, mapped, handednessScore)) {
      pendingConfirmFrames = 0
      if (now - lastResultTimeMs > 150L && _handState.value.isTracked) {
        clearActiveHand(now)
      }
      return
    }

    lastResultTimeMs = now
    if (!_handState.value.isTracked) {
      pendingConfirmFrames = if (handednessScore >= 0.72f) 2 else pendingConfirmFrames + 1
      if (pendingConfirmFrames < 2) {
        return
      }
    } else {
      pendingConfirmFrames = 2
    }

    processLandmarksIntoGestures(
      landmarks = mapped,
      handedness = handednessLabel,
      nowMs = now,
      isSimulated = false,
    )
  }

  /**
   * Allows driving the exact same XR gesture pipeline from the optional Hand Simulator Pad
   * on emulators or devices without a hand in camera view.
   */
  fun updateSimulatedHand(
    active: Boolean,
    cursorX: Float,
    cursorY: Float,
    pinchAmount: Float,
    gestureOverride: XrHandGesture = XrHandGesture.HOVER,
  ) {
    simulatorActive = active
    if (!active) {
      clearActiveHand(SystemClock.uptimeMillis())
      return
    }
    val now = SystemClock.uptimeMillis()
    val spread = (1f - pinchAmount.coerceIn(0f, 1f)) * 0.065f + 0.008f
    val landmarks = buildSyntheticHandLandmarks(cursorX, cursorY, spread, gestureOverride)
    processLandmarksIntoGestures(
      landmarks = landmarks,
      handedness = "Sim",
      nowMs = now,
      isSimulated = true,
    )
  }

  private fun processLandmarksIntoGestures(
    landmarks: List<HandPoint>,
    handedness: String,
    nowMs: Long,
    isSimulated: Boolean,
  ) {
    val wrist = landmarks[0]
    val thumbTip = landmarks[4]
    val indexMcp = landmarks[5]
    val indexPip = landmarks[6]
    val indexTip = landmarks[8]
    val middleMcp = landmarks[9]
    val middlePip = landmarks[10]
    val middleTip = landmarks[12]
    val ringMcp = landmarks[13]
    val ringPip = landmarks[14]
    val ringTip = landmarks[16]
    val pinkyMcp = landmarks[17]
    val pinkyPip = landmarks[18]
    val pinkyTip = landmarks[20]

    val handScale = hypot(wrist.x - middleMcp.x, wrist.y - middleMcp.y).coerceAtLeast(0.045f)
    val pinchRatio = computePinchRatio(thumbTip, indexTip, handScale)
    val middlePinchRatio = computePinchRatio(thumbTip, middleTip, handScale)

    val pinchProgress = ((0.82f - pinchRatio) / (0.82f - 0.30f)).coerceIn(0f, 1f)

    // Cursor hangs cleanly at the midpoint between thumb tip and index fingertip
    val rawCursorX = ((thumbTip.x + indexTip.x) * 0.5f).coerceIn(0.01f, 0.99f)
    val rawCursorY = ((thumbTip.y + indexTip.y) * 0.5f).coerceIn(0.01f, 0.99f)

    if (!hasSmoothCursor) {
      smoothCursorX = rawCursorX
      smoothCursorY = rawCursorY
      hasSmoothCursor = true
    } else {
      val distMove = hypot(rawCursorX - smoothCursorX, rawCursorY - smoothCursorY)
      // Dampen jitter when approaching pinch so the cursor stays locked on small targets
      val pinchDampen = if (pinchProgress > 0.68f && !isPinched) 0.45f else 1f
      val alpha = ((0.20f + distMove * 2.2f).coerceIn(0.20f, 0.62f)) * pinchDampen
      smoothCursorX += (rawCursorX - smoothCursorX) * alpha
      smoothCursorY += (rawCursorY - smoothCursorY) * alpha
    }

    // Finger extension / curl checks relative to wrist
    fun isExtended(tip: HandPoint, pip: HandPoint): Boolean {
      return hypot(tip.x - wrist.x, tip.y - wrist.y) >
        hypot(pip.x - wrist.x, pip.y - wrist.y) * 1.12f
    }

    fun isCurled(tip: HandPoint, mcp: HandPoint): Boolean {
      return hypot(tip.x - wrist.x, tip.y - wrist.y) <
        hypot(mcp.x - wrist.x, mcp.y - wrist.y) * 1.24f
    }

    fun isCompactFistFinger(tip: HandPoint, mcp: HandPoint): Boolean {
      return isCurled(tip, mcp) &&
        hypot(tip.x - middleMcp.x, tip.y - middleMcp.y) < handScale * 0.85f
    }

    val indexExtended = isExtended(indexTip, indexPip)
    val middleExtended = isExtended(middleTip, middlePip)
    val ringExtended = isExtended(ringTip, ringPip)
    val pinkyExtended = isExtended(pinkyTip, pinkyPip)

    val allCurled =
      isCompactFistFinger(indexTip, indexMcp) &&
        isCompactFistFinger(middleTip, middleMcp) &&
        isCompactFistFinger(ringTip, ringMcp) &&
        isCompactFistFinger(pinkyTip, pinkyMcp)

    val openPalmDetected =
      indexExtended && middleExtended && ringExtended && pinkyExtended && pinchRatio > 0.55f

    // 1. Primary Index-Thumb Pinch with Hysteresis
    val prevPinched = isPinched
    if (!isPinched && pinchRatio < 0.36f) {
      isPinched = true
      pinchStartTimeMs = nowMs
      clickPulseCounter++
      _events.tryEmit(XrGestureEvent.PointerDown(smoothCursorX, smoothCursorY))
    } else if (isPinched && pinchRatio > 0.48f) {
      isPinched = false
      lastPinchReleaseMs = nowMs
      _events.tryEmit(XrGestureEvent.PointerUp(smoothCursorX, smoothCursorY))
    } else if (isPinched) {
      _events.tryEmit(XrGestureEvent.PointerMove(smoothCursorX, smoothCursorY))
    }

    // 2. Secondary Middle-Thumb Pinch
    val middlePinchDetected = !isPinched && middlePinchRatio < 0.34f && indexExtended
    if (middlePinchDetected && !isMiddlePinched && nowMs > middlePinchCooldownUntilMs) {
      isMiddlePinched = true
      middlePinchCooldownUntilMs = nowMs + 600L
      clickPulseCounter++
      _events.tryEmit(XrGestureEvent.MiddlePinch(smoothCursorX, smoothCursorY))
    } else if (!middlePinchDetected) {
      isMiddlePinched = false
    }

    // Open hand is the natural hover/pointing posture; never auto-pop modal menus on raise
    val palmProgress = 0f
    palmHoldStartMs = 0L
    palmMenuTriggeredForHold = false

    // Closed Fist -> Drag top spatial window (suppressed during & right after pinch)
    val fistDetected =
      !isPinched &&
        (nowMs - lastPinchReleaseMs) > 220L &&
        pinchRatio > 0.38f &&
        allCurled &&
        !openPalmDetected
    if (fistDetected) {
      if (wasFist) {
        val dx = smoothCursorX - prevFistX
        val dy = smoothCursorY - prevFistY
        if (hypot(dx, dy) > 0.002f) {
          _events.tryEmit(XrGestureEvent.FistMove(dx, dy))
        }
      }
      prevFistX = smoothCursorX
      prevFistY = smoothCursorY
      wasFist = true
    } else {
      wasFist = false
    }

    val gesture =
      when {
        isPinched && (nowMs - pinchStartTimeMs) > 210L -> XrHandGesture.PINCH_HOLD
        isPinched || prevPinched -> XrHandGesture.PINCH_CLICK
        isMiddlePinched -> XrHandGesture.MIDDLE_PINCH
        fistDetected -> XrHandGesture.FIST_GRAB
        else -> XrHandGesture.HOVER
      }

    _handState.value =
      XrHandState(
        isTracked = true,
        modelReady = _handState.value.modelReady || isSimulated,
        errorMessage = _handState.value.errorMessage,
        handedness = handedness,
        landmarks = landmarks,
        thumbTip = thumbTip,
        indexTip = indexTip,
        cursorNorm = HandPoint(smoothCursorX, smoothCursorY),
        pinchProgress = pinchProgress,
        palmDwellProgress = palmProgress,
        gesture = gesture,
        isPinching = isPinched,
        clickPulseTick = clickPulseCounter,
        isSimulated = isSimulated,
      )
  }

  private fun clearActiveHand(nowMs: Long) {
    if (isPinched) {
      isPinched = false
      _events.tryEmit(XrGestureEvent.PointerUp(smoothCursorX, smoothCursorY))
    }
    isMiddlePinched = false
    palmHoldStartMs = 0L
    palmMenuTriggeredForHold = false
    pendingConfirmFrames = 0
    wasFist = false
    hasSmoothCursor = false
    lastResultTimeMs = nowMs

    _handState.value =
      _handState.value.copy(
        isTracked = false,
        landmarks = emptyList(),
        pinchProgress = 0f,
        palmDwellProgress = 0f,
        gesture = XrHandGesture.NONE,
        isPinching = false,
        isSimulated = false,
      )
  }

  private fun buildSyntheticHandLandmarks(
    cx: Float,
    cy: Float,
    pinchSpread: Float,
    gestureOverride: XrHandGesture,
  ): List<HandPoint> {
    val wrist = HandPoint(cx + 0.04f, cy + 0.17f)
    val thumbTip = HandPoint(cx - pinchSpread * 0.6f, cy + pinchSpread * 0.45f)
    val indexTip = HandPoint(cx + pinchSpread * 0.6f, cy - pinchSpread * 0.45f)

    val curl = if (gestureOverride == XrHandGesture.FIST_GRAB) 0.04f else 0.11f
    val middleTip =
      if (gestureOverride == XrHandGesture.MIDDLE_PINCH) {
        HandPoint(thumbTip.x + 0.005f, thumbTip.y - 0.005f)
      } else {
        HandPoint(cx + 0.04f, cy - curl)
      }
    val ringTip = HandPoint(cx + 0.08f, cy - curl * 0.9f)
    val pinkyTip = HandPoint(cx + 0.12f, cy - curl * 0.75f)

    return listOf(
      wrist, // 0 WRIST
      HandPoint(cx - 0.04f, cy + 0.13f), // 1 THUMB_CMC
      HandPoint(cx - 0.06f, cy + 0.09f), // 2 THUMB_MCP
      HandPoint(cx - 0.04f, cy + 0.05f), // 3 THUMB_IP
      thumbTip, // 4 THUMB_TIP
      HandPoint(cx + 0.00f, cy + 0.06f), // 5 INDEX_MCP
      HandPoint(cx + 0.01f, cy + 0.02f), // 6 INDEX_PIP
      HandPoint(cx + 0.02f, cy - 0.01f), // 7 INDEX_DIP
      indexTip, // 8 INDEX_TIP
      HandPoint(cx + 0.035f, cy + 0.055f), // 9 MIDDLE_MCP
      HandPoint(cx + 0.038f, cy + 0.01f), // 10 MIDDLE_PIP
      HandPoint(cx + 0.04f, cy - 0.04f), // 11 MIDDLE_DIP
      middleTip, // 12 MIDDLE_TIP
      HandPoint(cx + 0.065f, cy + 0.065f), // 13 RING_MCP
      HandPoint(cx + 0.072f, cy + 0.02f), // 14 RING_PIP
      HandPoint(cx + 0.078f, cy - 0.03f), // 15 RING_DIP
      ringTip, // 16 RING_TIP
      HandPoint(cx + 0.095f, cy + 0.08f), // 17 PINKY_MCP
      HandPoint(cx + 0.105f, cy + 0.04f), // 18 PINKY_PIP
      HandPoint(cx + 0.115f, cy + 0.00f), // 19 PINKY_DIP
      pinkyTip, // 20 PINKY_TIP
    )
  }

  fun close() {
    runCatching { handLandmarker?.close() }
    handLandmarker = null
    scope.cancel()
  }

  companion object {
    /**
     * Maps normalized MediaPipe frame coordinates to viewport coordinates matching PreviewView
     * FILL_CENTER without pre-clamping individual landmarks, preserving true inter-finger geometry.
     */
    fun mapFramePoint(
      fx: Float,
      fy: Float,
      fz: Float,
      frameAspect: Float,
      viewAspect: Float,
      reachGain: Float = 1.04f,
    ): HandPoint {
      var x = fx
      var y = fy
      val safeFrame = frameAspect.coerceIn(0.25f, 4f)
      val safeView = viewAspect.coerceIn(0.25f, 4f)
      if (safeFrame > safeView) {
        val scale = safeFrame / safeView
        x = (x - 0.5f) * scale + 0.5f
      } else if (safeFrame < safeView) {
        val scale = safeView / safeFrame
        y = (y - 0.5f) * scale + 0.5f
      }
      x = (x - 0.5f) * reachGain + 0.5f
      y = (y - 0.5f) * reachGain + 0.5f
      return HandPoint(x, y, fz)
    }

    fun computePinchRatio(a: HandPoint, b: HandPoint, handScale: Float): Float {
      return hypot(a.x - b.x, a.y - b.y) / handScale.coerceAtLeast(0.045f)
    }

    /**
     * Converts normalized viewport cursor delta (dx right+, dy down+) into spatial anchor
     * deltas matching SpatialWindowCard FOV projection (pitch up+).
     */
    fun normDeltaToAnchorDeg(deltaNormX: Float, deltaNormY: Float): Pair<Float, Float> {
      return (deltaNormX * SpatialStageMetrics.FOV_H_DEG) to
        (-deltaNormY * SpatialStageMetrics.FOV_V_DEG)
    }

    /**
     * Filters out background false positives, tiny noise blobs, and far off-crop edge artifacts
     * so they never get clamped into the screen corner as phantom hands/pinches.
     */
    fun isPlausibleHand(
      rawPoints: List<HandPoint>,
      mappedPoints: List<HandPoint>,
      handednessScore: Float,
    ): Boolean {
      if (rawPoints.size < 21 || mappedPoints.size < 21) return false
      if (handednessScore < 0.56f) return false

      val rawWrist = rawPoints[0]
      val rawThumbTip = rawPoints[4]
      val rawIndexTip = rawPoints[8]
      val rawMiddleMcp = rawPoints[9]

      val rawScale = hypot(rawWrist.x - rawMiddleMcp.x, rawWrist.y - rawMiddleMcp.y)
      if (rawScale < 0.042f) return false

      val rawMidX = (rawThumbTip.x + rawIndexTip.x) * 0.5f
      val rawMidY = (rawThumbTip.y + rawIndexTip.y) * 0.5f
      if (rawMidX !in 0.015f..0.985f || rawMidY !in 0.015f..0.985f) return false

      val mappedThumb = mappedPoints[4]
      val mappedIndex = mappedPoints[8]
      val mappedMidX = (mappedThumb.x + mappedIndex.x) * 0.5f
      val mappedMidY = (mappedThumb.y + mappedIndex.y) * 0.5f
      if (mappedMidX !in -0.05f..1.05f || mappedMidY !in -0.05f..1.05f) return false

      return true
    }
  }
}
