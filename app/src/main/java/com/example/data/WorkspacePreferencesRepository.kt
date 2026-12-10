package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AnchorMode
import com.example.model.OpticalMode
import com.example.model.OrientationLockMode
import com.example.model.VncConnectionMode
import com.example.model.VncProfile
import com.example.model.WebRtcSignalingMode
import com.example.model.WorkspaceSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.workspaceDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "prism_ar_workspace")

class WorkspacePreferencesRepository(private val context: Context) {

  private object Keys {
    val OPTICAL_MODE = stringPreferencesKey("optical_mode")
    val FLIP_X_AXIS = booleanPreferencesKey("flip_x_axis")
    val FLIP_Y_AXIS = booleanPreferencesKey("flip_y_axis")
    val HUD_BLACKOUT = booleanPreferencesKey("hud_blackout")
    val HUD_HIGH_CONTRAST = booleanPreferencesKey("hud_high_contrast")
    val SPATIAL_TRACKING = booleanPreferencesKey("spatial_tracking")
    val ANCHOR_MODE = stringPreferencesKey("anchor_mode")
    val ORIENTATION_LOCK = stringPreferencesKey("orientation_lock")
    val CAMERA_PASSTHROUGH = booleanPreferencesKey("camera_passthrough")
    val VR_IPD_OFFSET = floatPreferencesKey("vr_ipd_offset")
    val VR_VIEWPORT_PADDING = floatPreferencesKey("vr_viewport_padding")
    val HAND_TRACKING_ENABLED = booleanPreferencesKey("hand_tracking_enabled")
    val SHOW_HAND_SKELETON = booleanPreferencesKey("show_hand_skeleton")
    val HUD_FRONT_CAMERA_HANDS = booleanPreferencesKey("hud_front_camera_hands")
    val STEALTH_MODE = booleanPreferencesKey("stealth_mode")
    val VNC_PROFILES_JSON = stringPreferencesKey("vnc_profiles_json")
  }

  val settingsFlow: Flow<WorkspaceSettings> =
    context.workspaceDataStore.data.map { prefs ->
      val modeName = prefs[Keys.OPTICAL_MODE] ?: OpticalMode.NORMAL.name
      val mode =
        OpticalMode.entries.firstOrNull { it.name == modeName } ?: OpticalMode.NORMAL
      val anchorName = prefs[Keys.ANCHOR_MODE] ?: AnchorMode.WORLD.name
      val anchorMode =
        AnchorMode.entries.firstOrNull { it.name == anchorName } ?: AnchorMode.WORLD
      val orientName = prefs[Keys.ORIENTATION_LOCK] ?: OrientationLockMode.AUTO_ROTATE.name
      val orientMode =
        OrientationLockMode.entries.firstOrNull { it.name == orientName }
          ?: OrientationLockMode.AUTO_ROTATE
      WorkspaceSettings(
        opticalMode = mode,
        flipXAxis = prefs[Keys.FLIP_X_AXIS] ?: false,
        flipYAxis = prefs[Keys.FLIP_Y_AXIS] ?: false,
        hudBlackoutBackdrop = prefs[Keys.HUD_BLACKOUT] ?: true,
        hudHighContrastGlow = prefs[Keys.HUD_HIGH_CONTRAST] ?: true,
        spatialTrackingEnabled = prefs[Keys.SPATIAL_TRACKING] ?: true,
        anchorMode = anchorMode,
        orientationLockMode = orientMode,
        cameraPassthroughEnabled = prefs[Keys.CAMERA_PASSTHROUGH] ?: true,
        vrIpdOffsetDp = prefs[Keys.VR_IPD_OFFSET] ?: 14f,
        vrViewportPaddingDp = prefs[Keys.VR_VIEWPORT_PADDING] ?: 8f,
        handTrackingEnabled = prefs[Keys.HAND_TRACKING_ENABLED] ?: true,
        showHandSkeleton = prefs[Keys.SHOW_HAND_SKELETON] ?: true,
        hudFrontCameraHands = prefs[Keys.HUD_FRONT_CAMERA_HANDS] ?: true,
        stealthModeEnabled = prefs[Keys.STEALTH_MODE] ?: false,
      )
    }

  val savedProfilesFlow: Flow<List<VncProfile>> =
    context.workspaceDataStore.data.map { prefs ->
      val raw = prefs[Keys.VNC_PROFILES_JSON] ?: "[]"
      parseProfiles(raw)
    }

  suspend fun updateSettings(settings: WorkspaceSettings) {
    context.workspaceDataStore.edit { prefs ->
      prefs[Keys.OPTICAL_MODE] = settings.opticalMode.name
      prefs[Keys.FLIP_X_AXIS] = settings.flipXAxis
      prefs[Keys.FLIP_Y_AXIS] = settings.flipYAxis
      prefs[Keys.HUD_BLACKOUT] = settings.hudBlackoutBackdrop
      prefs[Keys.HUD_HIGH_CONTRAST] = settings.hudHighContrastGlow
      prefs[Keys.SPATIAL_TRACKING] = settings.spatialTrackingEnabled
      prefs[Keys.ANCHOR_MODE] = settings.anchorMode.name
      prefs[Keys.ORIENTATION_LOCK] = settings.orientationLockMode.name
      prefs[Keys.CAMERA_PASSTHROUGH] = settings.cameraPassthroughEnabled
      prefs[Keys.VR_IPD_OFFSET] = settings.vrIpdOffsetDp
      prefs[Keys.VR_VIEWPORT_PADDING] = settings.vrViewportPaddingDp
      prefs[Keys.HAND_TRACKING_ENABLED] = settings.handTrackingEnabled
      prefs[Keys.SHOW_HAND_SKELETON] = settings.showHandSkeleton
      prefs[Keys.HUD_FRONT_CAMERA_HANDS] = settings.hudFrontCameraHands
      prefs[Keys.STEALTH_MODE] = settings.stealthModeEnabled
    }
  }

  suspend fun saveProfile(profile: VncProfile) {
    context.workspaceDataStore.edit { prefs ->
      val current = parseProfiles(prefs[Keys.VNC_PROFILES_JSON] ?: "[]").toMutableList()
      current.removeAll { it.id == profile.id }
      current.add(0, profile)
      prefs[Keys.VNC_PROFILES_JSON] = serializeProfiles(current.take(20))
    }
  }

  suspend fun deleteProfile(profileId: String) {
    context.workspaceDataStore.edit { prefs ->
      val current = parseProfiles(prefs[Keys.VNC_PROFILES_JSON] ?: "[]").toMutableList()
      current.removeAll { it.id == profileId }
      prefs[Keys.VNC_PROFILES_JSON] = serializeProfiles(current)
    }
  }

  private fun parseProfiles(raw: String): List<VncProfile> {
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
          for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val modeStr = obj.optString("mode", VncConnectionMode.WEB_NOVNC_URL.name)
            val mode =
              VncConnectionMode.entries.firstOrNull { it.name == modeStr }
                ?: VncConnectionMode.WEB_NOVNC_URL
            val rtcModeStr = obj.optString("webrtcSignalingMode", WebRtcSignalingMode.WEBSOCKET.name)
            val rtcMode =
              WebRtcSignalingMode.entries.firstOrNull { it.name == rtcModeStr }
                ?: WebRtcSignalingMode.WEBSOCKET
            add(
              VncProfile(
                id = obj.optString("id"),
                label = obj.optString("label"),
                mode = mode,
                host = obj.optString("host"),
                port = obj.optInt("port", 5900),
                webUrl = obj.optString("webUrl"),
                username = obj.optString("username"),
                apolloWebPort = obj.optInt("apolloWebPort", 47990),
                webrtcSignalingMode = rtcMode,
                webrtcStunUrl = obj.optString("webrtcStunUrl", "stun:stun.l.google.com:19302"),
                webrtcTurnUrl = obj.optString("webrtcTurnUrl"),
                webrtcTurnUser = obj.optString("webrtcTurnUser"),
                webrtcTurnPass = obj.optString("webrtcTurnPass"),
                webrtcCodec = obj.optString("webrtcCodec", "H264"),
                webrtcForceRelay = obj.optBoolean("webrtcForceRelay", false),
                webrtcCreateOffer = obj.optBoolean("webrtcCreateOffer", true),
              )
            )
          }
        }
      }
      .getOrDefault(emptyList())
  }

  private fun serializeProfiles(profiles: List<VncProfile>): String {
    val arr = JSONArray()
    profiles.forEach { p ->
      arr.put(
        JSONObject().apply {
          put("id", p.id)
          put("label", p.label)
          put("mode", p.mode.name)
          put("host", p.host)
          put("port", p.port)
          put("webUrl", p.webUrl)
          put("username", p.username)
          put("apolloWebPort", p.apolloWebPort)
          put("webrtcSignalingMode", p.webrtcSignalingMode.name)
          put("webrtcStunUrl", p.webrtcStunUrl)
          put("webrtcTurnUrl", p.webrtcTurnUrl)
          put("webrtcTurnUser", p.webrtcTurnUser)
          put("webrtcTurnPass", p.webrtcTurnPass)
          put("webrtcCodec", p.webrtcCodec)
          put("webrtcForceRelay", p.webrtcForceRelay)
          put("webrtcCreateOffer", p.webrtcCreateOffer)
        }
      )
    }
    return arr.toString()
  }
}
