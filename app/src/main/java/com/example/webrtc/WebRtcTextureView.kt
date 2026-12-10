package com.example.webrtc

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Hardware-accelerated WebRTC VideoSink backed by TextureView + EglRenderer so spatial
 * 3D transforms, HUD X/Y mirror flips, Z-ordering, and VR right-eye TextureView mirroring
 * all compose natively without SurfaceView Z-punching issues.
 */
class WebRtcTextureView(context: Context) :
  TextureView(context), TextureView.SurfaceTextureListener, VideoSink {

  private val eglRenderer = EglRenderer("PrismWebRtc")
  private var eglInitialized = false
  private var surfaceCreated = false

  var onFrameStats: ((width: Int, height: Int) -> Unit)? = null

  init {
    isOpaque = true
    surfaceTextureListener = this
  }

  fun initEgl(sharedContext: EglBase.Context) {
    if (eglInitialized) return
    eglInitialized = true
    eglRenderer.init(sharedContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
    val st = surfaceTexture
    if (st != null && !surfaceCreated && width > 0 && height > 0) {
      surfaceCreated = true
      eglRenderer.createEglSurface(st)
      eglRenderer.setLayoutAspectRatio(width.toFloat() / height.toFloat())
    }
  }

  override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
    if (eglInitialized && !surfaceCreated) {
      surfaceCreated = true
      eglRenderer.createEglSurface(surface)
    }
    if (eglInitialized && height > 0) {
      eglRenderer.setLayoutAspectRatio(width.toFloat() / height.toFloat())
    }
  }

  override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
    if (eglInitialized && height > 0) {
      eglRenderer.setLayoutAspectRatio(width.toFloat() / height.toFloat())
    }
  }

  override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
    if (eglInitialized && surfaceCreated) {
      surfaceCreated = false
      val latch = CountDownLatch(1)
      eglRenderer.releaseEglSurface { latch.countDown() }
      runCatching { latch.await(1500, TimeUnit.MILLISECONDS) }
    }
    return true
  }

  override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

  override fun onFrame(frame: VideoFrame) {
    onFrameStats?.invoke(frame.rotatedWidth, frame.rotatedHeight)
    if (eglInitialized && surfaceCreated) {
      eglRenderer.onFrame(frame)
    }
  }

  fun releaseRenderer() {
    if (eglInitialized) {
      if (surfaceCreated) {
        surfaceCreated = false
        val latch = CountDownLatch(1)
        eglRenderer.releaseEglSurface { latch.countDown() }
        latch.await(1, TimeUnit.SECONDS)
      }
      eglInitialized = false
      eglRenderer.release()
    }
  }
}
