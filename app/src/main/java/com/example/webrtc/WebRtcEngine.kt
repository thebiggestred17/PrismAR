package com.example.webrtc

import android.content.Context
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * Process-wide singleton holding initialized WebRTC PeerConnectionFactory and shared EGL context.
 * Receive-only audio playback uses JavaAudioDeviceModule without forcing microphone capture.
 */
object WebRtcEngine {
  @Volatile
  private var initialized = false

  @Volatile
  private var eglBase: EglBase? = null

  @Volatile
  private var factory: PeerConnectionFactory? = null

  private val lock = Any()

  fun ensureInitialized(context: Context): Pair<PeerConnectionFactory, EglBase.Context> {
    val existingFactory = factory
    val existingEgl = eglBase
    if (initialized && existingFactory != null && existingEgl != null) {
      return existingFactory to existingEgl.eglBaseContext
    }
    synchronized(lock) {
      if (!initialized) {
        val appCtx = context.applicationContext
        PeerConnectionFactory.initialize(
          PeerConnectionFactory.InitializationOptions.builder(appCtx)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        )
        val rootEgl = EglBase.create()
        val audioDeviceModule =
          JavaAudioDeviceModule.builder(appCtx)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .setUseStereoOutput(true)
            .createAudioDeviceModule()
        val decoderFactory = DefaultVideoDecoderFactory(rootEgl.eglBaseContext)
        val encoderFactory = DefaultVideoEncoderFactory(rootEgl.eglBaseContext, true, true)
        val pcf =
          PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDeviceModule)
            .setVideoDecoderFactory(decoderFactory)
            .setVideoEncoderFactory(encoderFactory)
            .createPeerConnectionFactory()
        audioDeviceModule.release()
        eglBase = rootEgl
        factory = pcf
        initialized = true
      }
      return factory!! to eglBase!!.eglBaseContext
    }
  }
}
