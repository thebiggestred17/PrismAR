package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Display
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.model.SpatialPose
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.OpticalTeal
import com.example.ui.theme.PureBlackHud
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Thread-safe double-buffered frame relay from CameraX ImageAnalysis so VR Right Eye
 * always receives live camera passthrough even if TextureView.getBitmap() lags or is unavailable.
 */
class VrCameraFrameRelay {
  @Volatile
  var latestBitmap: Bitmap? = null
    private set

  val frameTick = mutableLongStateOf(0L)

  private var rawBufferBitmap: Bitmap? = null
  private var rowScratch: ByteArray? = null
  private val rotateMatrix = Matrix()

  fun publishFromImageProxy(imageProxy: ImageProxy, mirrorHorizontal: Boolean) {
    runCatching {
      val width = imageProxy.width
      val height = imageProxy.height
      if (width <= 0 || height <= 0) return

      val plane = imageProxy.planes[0]
      val buffer = plane.buffer
      buffer.rewind()

      val raw =
        if (rawBufferBitmap == null || rawBufferBitmap?.width != width || rawBufferBitmap?.height != height) {
          Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { rawBufferBitmap = it }
        } else {
          rawBufferBitmap!!
        }

      val rowStride = plane.rowStride
      val tightRowBytes = width * 4
      if (rowStride == tightRowBytes) {
        raw.copyPixelsFromBuffer(buffer)
      } else {
        val scratch =
          if (rowScratch == null || rowScratch!!.size < tightRowBytes * height) {
            ByteArray(tightRowBytes * height).also { rowScratch = it }
          } else {
            rowScratch!!
          }
        val skip = rowStride - tightRowBytes
        for (row in 0 until height) {
          buffer.get(scratch, row * tightRowBytes, tightRowBytes)
          if (row < height - 1 && skip > 0) {
            buffer.position(buffer.position() + skip)
          }
        }
        raw.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(scratch, 0, tightRowBytes * height))
      }

      val rot = imageProxy.imageInfo.rotationDegrees
      rotateMatrix.reset()
      if (rot != 0) {
        rotateMatrix.postRotate(rot.toFloat())
      }
      if (mirrorHorizontal) {
        rotateMatrix.postScale(-1f, 1f)
      }
      val rotated =
        if (rot == 0 && !mirrorHorizontal) {
          raw.copy(Bitmap.Config.ARGB_8888, false)
        } else {
          Bitmap.createBitmap(raw, 0, 0, width, height, rotateMatrix, false)
        }
      latestBitmap = rotated
      frameTick.longValue = frameTick.longValue + 1L
    }
  }

  fun clear() {
    latestBitmap = null
  }
}

@Composable
fun CameraPassthroughLayer(
  enabled: Boolean,
  hasPermission: Boolean,
  pureBlackHud: Boolean,
  handTrackingEnabled: Boolean,
  preferFrontCameraForHandsOnly: Boolean,
  pose: SpatialPose,
  showSpatialGrid: Boolean,
  modifier: Modifier = Modifier,
  vrMirrorRelay: VrCameraFrameRelay? = null,
  onPreviewViewReady: (PreviewView?) -> Unit = {},
  onHandAnalysisFrame: ((ImageProxy, Boolean) -> Unit)? = null,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  val shouldShowPreview = enabled && hasPermission && !pureBlackHud
  val shouldMirrorAnalysis = shouldShowPreview && vrMirrorRelay != null
  val shouldAnalyzeHands =
    hasPermission &&
      handTrackingEnabled &&
      onHandAnalysisFrame != null &&
      (shouldShowPreview || (pureBlackHud && preferFrontCameraForHandsOnly))
  val shouldBindAnalysis = shouldAnalyzeHands || shouldMirrorAnalysis

  val useFrontCamera = pureBlackHud && preferFrontCameraForHandsOnly

  Box(
    modifier =
      modifier
        .fillMaxSize()
        .background(if (pureBlackHud) PureBlackHud else ObsidianVoid)
  ) {
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }

    if (shouldShowPreview) {
      AndroidView(
        factory = { ctx ->
          PreviewView(ctx).apply {
            // COMPATIBLE mode uses TextureView so graphicsLayer X/Y reflection & rounded clips work cleanly
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            previewViewRef = this
            onPreviewViewReady(this)
          }
        },
        modifier = Modifier.fillMaxSize(),
      )
    }

    // Wait until PreviewView is created if preview is requested so we never double-bind or race
    val readyToBind = (shouldShowPreview && previewViewRef != null) || (!shouldShowPreview && shouldBindAnalysis)

    if (readyToBind) {
      DisposableEffect(
        lifecycleOwner,
        previewViewRef,
        shouldShowPreview,
        shouldBindAnalysis,
        shouldAnalyzeHands,
        useFrontCamera,
        vrMirrorRelay,
      ) {
        val pv = previewViewRef
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        var boundProvider: ProcessCameraProvider? = null
        val boundUseCases = mutableListOf<UseCase>()
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val analysisExecutor = Executors.newSingleThreadExecutor()
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        var previewRef: Preview? = null
        var analysisRef: ImageAnalysis? = null
        var isDisposed = false

        fun currentDisplayRotation(): Int =
          displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0

        val displayListener =
          object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
              if (displayId != Display.DEFAULT_DISPLAY || isDisposed) return
              val rot = currentDisplayRotation()
              previewRef?.targetRotation = rot
              analysisRef?.targetRotation = rot
            }
          }
        displayManager?.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))

        cameraProviderFuture.addListener(
          {
            if (isDisposed) return@addListener
            runCatching {
              val provider = cameraProviderFuture.get()
              if (isDisposed) return@addListener
              boundProvider = provider

              val preferredSelector =
                if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA
                else CameraSelector.DEFAULT_BACK_CAMERA
              val fallbackSelector =
                if (useFrontCamera) CameraSelector.DEFAULT_BACK_CAMERA
                else CameraSelector.DEFAULT_FRONT_CAMERA

              val isFront: Boolean
              val selector =
                when {
                  provider.hasCamera(preferredSelector) -> {
                    isFront = useFrontCamera
                    preferredSelector
                  }
                  provider.hasCamera(fallbackSelector) -> {
                    isFront = !useFrontCamera
                    fallbackSelector
                  }
                  else -> {
                    isFront = false
                    null
                  }
                }

              if (selector != null) {
                boundUseCases.clear()
                val initialRot = currentDisplayRotation()

                if (shouldShowPreview && pv != null) {
                  val previewResSelector =
                    ResolutionSelector.Builder()
                      .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                      .build()
                  val preview =
                    Preview.Builder()
                      .setResolutionSelector(previewResSelector)
                      .setTargetRotation(initialRot)
                      .build()
                      .also { it.surfaceProvider = pv.surfaceProvider }
                  previewRef = preview
                  boundUseCases.add(preview)
                }

                if (shouldBindAnalysis) {
                  val resolutionSelector =
                    ResolutionSelector.Builder()
                      .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                      .setResolutionStrategy(
                        ResolutionStrategy(
                          Size(640, 480),
                          ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        )
                      )
                      .build()

                  val analysis =
                    ImageAnalysis.Builder()
                      .setResolutionSelector(resolutionSelector)
                      .setTargetRotation(initialRot)
                      .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                      .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                      .build()
                  analysisRef = analysis

                  analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    if (isDisposed) {
                      imageProxy.close()
                      return@setAnalyzer
                    }
                    val liveRot = currentDisplayRotation()
                    if (analysis.targetRotation != liveRot) {
                      analysis.targetRotation = liveRot
                    }
                    vrMirrorRelay?.publishFromImageProxy(imageProxy, mirrorHorizontal = isFront)
                    if (shouldAnalyzeHands && onHandAnalysisFrame != null) {
                      onHandAnalysisFrame(imageProxy, isFront)
                    } else {
                      imageProxy.close()
                    }
                  }
                  boundUseCases.add(analysis)
                }

                if (boundUseCases.isNotEmpty() && !isDisposed) {
                  provider.unbindAll()
                  provider.bindToLifecycle(
                    lifecycleOwner,
                    selector,
                    *boundUseCases.toTypedArray(),
                  )
                }
              }
            }
          },
          mainExecutor,
        )

        onDispose {
          isDisposed = true
          displayManager?.unregisterDisplayListener(displayListener)
          previewRef = null
          analysisRef = null
          if (!shouldShowPreview) onPreviewViewReady(null)
          runCatching {
            if (boundUseCases.isNotEmpty()) {
              boundProvider?.unbind(*boundUseCases.toTypedArray())
            }
          }
          boundUseCases.clear()
          analysisExecutor.shutdown()
        }
      }
    }

    if (showSpatialGrid && !pureBlackHud) {
      SpatialHorizonReticle(pose = pose, subtle = shouldShowPreview)
    }
  }
}

@Composable
fun SpatialHorizonReticle(
  pose: SpatialPose,
  subtle: Boolean,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier.fillMaxSize()) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val lineAlpha = if (subtle) 0.16f else 0.28f
    val horizonColor = OpticalCyan.copy(alpha = lineAlpha)
    val accentColor = OpticalTeal.copy(alpha = lineAlpha + 0.12f)

    // Shift artificial horizon opposite to head pitch & translation
    val pitchShift = pose.pitchDeg * 5.5f + pose.tyMeters * 36f
    val yawShift = -pose.yawDeg * 4.5f - pose.txMeters * 36f
    val horizonY = (cy + pitchShift).coerceIn(size.height * 0.12f, size.height * 0.88f)

    // Subtle spatial perspective grid when camera is off
    if (!subtle) {
      val step = 72f
      val offsetX = ((yawShift % step) + step) % step
      var gx = offsetX
      while (gx < size.width) {
        drawLine(
          color = Color(0xFF1E293B).copy(alpha = 0.45f),
          start = Offset(gx, 0f),
          end = Offset(gx, size.height),
          strokeWidth = 1f,
        )
        gx += step
      }
      val offsetY = ((pitchShift % step) + step) % step
      var gy = offsetY
      while (gy < size.height) {
        drawLine(
          color = Color(0xFF1E293B).copy(alpha = 0.45f),
          start = Offset(0f, gy),
          end = Offset(size.width, gy),
          strokeWidth = 1f,
        )
        gy += step
      }
    }

    // Horizon dashed reference lines
    drawLine(
      color = horizonColor,
      start = Offset(size.width * 0.12f, horizonY),
      end = Offset(cx - 42f, horizonY),
      strokeWidth = 1.5f,
    )
    drawLine(
      color = horizonColor,
      start = Offset(cx + 42f, horizonY),
      end = Offset(size.width * 0.88f, horizonY),
      strokeWidth = 1.5f,
    )

    // Center optical reticle
    drawCircle(
      color = accentColor,
      radius = 18f,
      center = Offset(cx, cy),
      style = Stroke(width = 1.5f),
    )
    drawCircle(
      color = accentColor,
      radius = 2.5f,
      center = Offset(cx, cy),
    )
  }
}

/**
 * Mirrors live camera frames into the Right-Eye VR pane using both the CameraX ImageAnalysis
 * relay (with center-crop matching FILL_CENTER) and Left-Eye TextureView bitmap sampling.
 */
@Composable
fun CameraMirrorEyeView(
  sourcePreviewView: PreviewView?,
  frameRelay: VrCameraFrameRelay? = null,
  modifier: Modifier = Modifier,
) {
  var mirrorViewRef by remember { mutableStateOf<MirrorBitmapView?>(null) }

  AndroidView(
    factory = { ctx ->
      MirrorBitmapView(ctx).also { mirrorViewRef = it }
    },
    modifier = modifier.fillMaxSize(),
  )

  LaunchedEffect(sourcePreviewView, frameRelay, mirrorViewRef) {
    val target = mirrorViewRef ?: return@LaunchedEffect
    var reusableBitmap: Bitmap? = null
    var lastRelayTick = -1L
    while (isActive) {
      val relayBmp = frameRelay?.latestBitmap
      val relayTick = frameRelay?.frameTick?.longValue ?: 0L
      if (relayBmp != null && relayTick != lastRelayTick) {
        lastRelayTick = relayTick
        target.updateBitmap(relayBmp, centerCrop = true)
      } else if (relayBmp == null) {
        val src = sourcePreviewView
        val tex = src?.let { findTextureView(it) }
        if (tex != null && tex.isAvailable && tex.width > 0 && tex.height > 0) {
          val w = (tex.width / 2).coerceAtLeast(160)
          val h = (tex.height / 2).coerceAtLeast(120)
          val bmp =
            if (reusableBitmap == null || reusableBitmap.width != w || reusableBitmap.height != h) {
              reusableBitmap?.recycle()
              Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { reusableBitmap = it }
            } else {
              reusableBitmap
            }
          if (bmp != null) {
            tex.getBitmap(bmp)
            target.updateBitmap(bmp, centerCrop = false)
          }
        }
      }
      delay(24L)
    }
  }
}

private fun findTextureView(view: View): TextureView? {
  if (view is TextureView) return view
  if (view is android.view.ViewGroup) {
    for (i in 0 until view.childCount) {
      val found = findTextureView(view.getChildAt(i))
      if (found != null) return found
    }
  }
  return null
}

private class MirrorBitmapView(context: android.content.Context) : View(context) {
  private var currentBitmap: Bitmap? = null
  private var useCenterCrop: Boolean = true
  private val dstRectF = RectF()
  private val dstRect = Rect()

  fun updateBitmap(bmp: Bitmap, centerCrop: Boolean) {
    currentBitmap = bmp
    useCenterCrop = centerCrop
    invalidate()
  }

  override fun onDraw(canvas: android.graphics.Canvas) {
    super.onDraw(canvas)
    val bmp = currentBitmap ?: return
    if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0 || width <= 0 || height <= 0) return

    if (useCenterCrop) {
      val scale = max(width.toFloat() / bmp.width.toFloat(), height.toFloat() / bmp.height.toFloat())
      val drawW = bmp.width * scale
      val drawH = bmp.height * scale
      val left = (width - drawW) / 2f
      val top = (height - drawH) / 2f
      dstRectF.set(left, top, left + drawW, top + drawH)
      canvas.drawBitmap(bmp, null, dstRectF, null)
    } else {
      dstRect.set(0, 0, width, height)
      canvas.drawBitmap(bmp, null, dstRect, null)
    }
  }
}
