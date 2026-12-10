package com.example.ui.components

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.apollo.ApolloKeyMap
import com.example.model.SpatialWindow
import com.example.model.WebRtcSignalingMode
import com.example.ui.theme.ElevatedGlassSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.HudAmber
import com.example.ui.theme.HudPhosphorGreen
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.OpticalTeal
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.webrtc.WebRtcConfig
import com.example.webrtc.WebRtcEngine
import com.example.webrtc.WebRtcPhase
import com.example.webrtc.WebRtcSession
import com.example.webrtc.WebRtcTextureView
import kotlin.math.hypot

@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun WebRtcStreamWindowContent(
  window: SpatialWindow,
  compact: Boolean,
  isMirrorEye: Boolean,
  streamRegistry: SpatialStreamTextureRegistry,
) {
  if (isMirrorEye) {
    MirroredStreamTextureView(sourceTexture = streamRegistry.textures[window.id])
    return
  }

  val context = LocalContext.current
  var sessionKey by remember(window.id, window.reloadNonce) { mutableIntStateOf(window.reloadNonce) }
  val session =
    remember(
      window.id,
      window.browserUrl,
      window.webrtcSignalingMode,
      window.webrtcStunUrl,
      window.webrtcTurnUrl,
      window.webrtcCodec,
      window.webrtcForceRelay,
      window.webrtcCreateOffer,
      sessionKey,
    ) {
      WebRtcSession(
        context = context,
        config =
          WebRtcConfig(
            signalingUrl = window.browserUrl,
            signalingMode = window.webrtcSignalingMode,
            stunUrl = window.webrtcStunUrl,
            turnUrl = window.webrtcTurnUrl,
            turnUsername = window.webrtcTurnUser,
            turnCredential = window.webrtcTurnPass,
            authToken = window.webrtcAuthToken,
            preferredCodec = window.webrtcCodec,
            forceTurnRelay = window.webrtcForceRelay,
            createOfferOnConnect = window.webrtcCreateOffer,
            allowSelfSignedLanTls = window.allowSelfSignedLanSsl,
          ),
      )
    }

  val rtcState by session.state.collectAsStateWithLifecycle()
  val latestInteractionLocked by rememberUpdatedState(window.interactionLockedToContent)

  var showKeyBar by remember(window.id) { mutableStateOf(false) }
  var showSdpPanel by remember(window.id) {
    mutableStateOf(window.webrtcSignalingMode == WebRtcSignalingMode.MANUAL_SDP)
  }
  var remoteSdpInput by remember(window.id) { mutableStateOf("") }
  var trackpadMode by remember(window.id) { mutableStateOf(false) }
  var touchMouseButton by remember(window.id) { mutableIntStateOf(1) }
  var stickyCtrl by remember(window.id) { mutableStateOf(false) }
  var stickyAlt by remember(window.id) { mutableStateOf(false) }
  var stickyShift by remember(window.id) { mutableStateOf(false) }
  var softTypeBuffer by remember(window.id) { mutableStateOf("") }

  var cursorX by remember(window.id) { mutableFloatStateOf(rtcState.videoWidth / 2f) }
  var cursorY by remember(window.id) { mutableFloatStateOf(rtcState.videoHeight / 2f) }

  LaunchedEffect(session) {
    session.start()
  }

  DisposableEffect(session) {
    onDispose {
      streamRegistry.textures.remove(window.id)
      session.stop()
    }
  }

  val dotColor =
    when (rtcState.phase) {
      WebRtcPhase.CONNECTED -> HudPhosphorGreen
      WebRtcPhase.ERROR -> SignalCoral
      else -> HudAmber
    }

  Column(modifier = Modifier.fillMaxSize().background(ObsidianVoid)) {
    if (!compact) {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .background(ElevatedGlassSurface.copy(alpha = 0.92f))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
        val dcBadge = if (rtcState.dataChannelState == "OPEN") "DC✓" else "DC:${rtcState.dataChannelState.take(4)}"
        Text(
          text =
            if (rtcState.phase == WebRtcPhase.CONNECTED) {
              "${rtcState.videoWidth}x${rtcState.videoHeight} • $dcBadge • ${rtcState.framesRendered}f"
            } else {
              "${rtcState.phase.label} • ICE:${rtcState.iceConnectionState}"
            },
          style = MaterialTheme.typography.labelSmall,
          color = dotColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(4.dp))
        RtcChipButton(
          label =
            when (touchMouseButton) {
              3 -> "R-Click"
              2 -> "M-Click"
              else -> "L-Click"
            },
          active = touchMouseButton != 1,
          testTag = "rtc_mouse_btn_${window.id}",
          onClick = {
            touchMouseButton =
              when (touchMouseButton) {
                1 -> 3
                3 -> 2
                else -> 1
              }
          },
        )
        RtcChipButton(
          label = if (trackpadMode) "Pad:ON" else "Pad",
          active = trackpadMode,
          testTag = "rtc_pad_btn_${window.id}",
          onClick = { trackpadMode = !trackpadMode },
        )
        RtcChipButton(
          label = "Keys",
          active = showKeyBar,
          testTag = "rtc_keys_btn_${window.id}",
          onClick = { showKeyBar = !showKeyBar },
        )
        RtcChipButton(
          label = "SDP",
          active = showSdpPanel,
          testTag = "rtc_sdp_btn_${window.id}",
          onClick = { showSdpPanel = !showSdpPanel },
        )
        RtcChipButton(
          label = "ICE↻",
          active = false,
          testTag = "rtc_ice_btn_${window.id}",
          onClick = { session.restartIce() },
        )
        RtcChipButton(
          label = "Retry",
          active = false,
          testTag = "rtc_retry_btn_${window.id}",
          onClick = { sessionKey += 1 },
        )
      }
    }

    // Optional Manual SDP / Signaling Diagnostic Strip
    if (showSdpPanel && !compact) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .background(ElevatedGlassSurface.copy(alpha = 0.94f))
            .border(1.dp, HairlineBorder)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "ICE ${rtcState.iceGatheringState} (${rtcState.candidatesGathered} cands) • ${rtcState.localSdpType.ifBlank { "no local SDP" }}",
            style = MaterialTheme.typography.labelSmall,
            color = OpticalCyan,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          RtcChipButton(
            label = "Copy Local",
            active = rtcState.localSdpText.isNotBlank(),
            testTag = "rtc_copy_sdp_${window.id}",
            onClick = {
              if (rtcState.localSdpText.isNotBlank()) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("PrismAR WebRTC SDP", rtcState.localSdpText))
              }
            },
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box(
            modifier =
              Modifier
                .weight(1f)
                .height(36.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ObsidianVoid)
                .border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart,
          ) {
            if (remoteSdpInput.isEmpty()) {
              Text("Paste remote SDP / JSON answer…", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            }
            BasicTextField(
              value = remoteSdpInput,
              onValueChange = { remoteSdpInput = it },
              singleLine = true,
              textStyle = MaterialTheme.typography.labelSmall.copy(color = TextPrimary, fontFamily = JetBrainsMonoFamily),
              cursorBrush = SolidColor(OpticalCyan),
              modifier = Modifier.fillMaxWidth(),
            )
          }
          RtcChipButton(
            label = "Apply",
            active = remoteSdpInput.isNotBlank(),
            testTag = "rtc_apply_sdp_${window.id}",
            onClick = {
              session.applyManualRemoteInput(remoteSdpInput)
              remoteSdpInput = ""
            },
          )
        }
      }
    }

    // Hardware TextureView Video Surface + Input Overlay
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      key(session) {
        AndroidView(
          factory = { ctx ->
            val (_, sharedEgl) = WebRtcEngine.ensureInitialized(ctx)
            var lastX = 0f
            var lastY = 0f
            var dragDist = 0f

            WebRtcTextureView(ctx).apply {
              isFocusable = true
              isFocusableInTouchMode = true
              initEgl(sharedEgl)
              onFrameStats = { w, h -> session.onVideoFrameRendered(w, h) }
              streamRegistry.textures[window.id] = this
              session.attachVideoSink(this)

              setOnGenericMotionListener { v, ev ->
                if (!ev.isFromSource(InputDevice.SOURCE_MOUSE)) return@setOnGenericMotionListener false
                val w = v.width.coerceAtLeast(1).toFloat()
                val h = v.height.coerceAtLeast(1).toFloat()
                val rw = rtcState.videoWidth.coerceAtLeast(1)
                val rh = rtcState.videoHeight.coerceAtLeast(1)
                val sx = ((ev.x / w) * rw).toInt().coerceIn(0, rw)
                val sy = ((ev.y / h) * rh).toInt().coerceIn(0, rh)
                when (ev.actionMasked) {
                  MotionEvent.ACTION_HOVER_MOVE -> {
                    session.sendMouseAbsolute(sx, sy, rw, rh)
                    true
                  }
                  MotionEvent.ACTION_SCROLL -> {
                    val vScroll = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
                    if (vScroll != 0f) {
                      session.sendMouseScroll(if (vScroll > 0f) 1 else -1)
                    }
                    true
                  }
                  else -> false
                }
              }

              setOnTouchListener { v, ev ->
                if (!latestInteractionLocked) return@setOnTouchListener false
              v.requestFocus()
              val isHwMouse = ev.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
              val vw = v.width.coerceAtLeast(1).toFloat()
              val vh = v.height.coerceAtLeast(1).toFloat()
              val rw = rtcState.videoWidth.coerceAtLeast(1)
              val rh = rtcState.videoHeight.coerceAtLeast(1)

              if (trackpadMode && !isHwMouse) {
                when (ev.actionMasked) {
                  MotionEvent.ACTION_DOWN -> {
                    lastX = ev.x
                    lastY = ev.y
                    dragDist = 0f
                  }
                  MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - lastX
                    val dy = ev.y - lastY
                    lastX = ev.x
                    lastY = ev.y
                    dragDist += hypot(dx, dy)
                    val scale = (rw / vw).coerceAtLeast(1.2f)
                    cursorX = (cursorX + dx * scale).coerceIn(0f, rw.toFloat())
                    cursorY = (cursorY + dy * scale).coerceIn(0f, rh.toFloat())
                    session.sendMouseAbsolute(cursorX.toInt(), cursorY.toInt(), rw, rh)
                  }
                  MotionEvent.ACTION_UP -> {
                    if (dragDist < 12f) {
                      session.sendMouseButton(touchMouseButton, down = true)
                      session.sendMouseButton(touchMouseButton, down = false)
                    }
                  }
                }
                return@setOnTouchListener true
              }

              val sx = ((ev.x / vw) * rw).toInt().coerceIn(0, rw)
              val sy = ((ev.y / vh) * rh).toInt().coerceIn(0, rh)
              val activeBtn =
                if (isHwMouse) {
                  when {
                    (ev.buttonState and MotionEvent.BUTTON_SECONDARY) != 0 -> 3
                    (ev.buttonState and MotionEvent.BUTTON_TERTIARY) != 0 -> 2
                    else -> 1
                  }
                } else {
                  touchMouseButton
                }

              when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                  session.sendMouseAbsolute(sx, sy, rw, rh)
                  session.sendMouseButton(activeBtn, down = true)
                }
                MotionEvent.ACTION_MOVE -> {
                  session.sendMouseAbsolute(sx, sy, rw, rh)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                  session.sendMouseAbsolute(sx, sy, rw, rh)
                  session.sendMouseButton(activeBtn, down = false)
                }
              }
              true
            }

            setOnKeyListener { _, keyCode, keyEvent ->
              if (!latestInteractionLocked) return@setOnKeyListener false
              val vk = ApolloKeyMap.androidKeyCodeToWindowsVk(keyCode)
              if (vk == 0) return@setOnKeyListener false
              val mods = ApolloKeyMap.modifiersFromKeyEvent(keyEvent)
              when (keyEvent.action) {
                KeyEvent.ACTION_DOWN -> {
                  session.sendKey(vk, down = true, modifiersMask = mods)
                  true
                }
                KeyEvent.ACTION_UP -> {
                  session.sendKey(vk, down = false, modifiersMask = mods)
                  true
                }
                else -> false
              }
            }
          }
        },
        onRelease = { view ->
          session.attachVideoSink(null)
          view.releaseRenderer()
        },
        modifier = Modifier.fillMaxSize(),
      )
      }

      if (rtcState.framesRendered == 0L) {
        Column(
          modifier =
            Modifier
              .align(Alignment.Center)
              .padding(14.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(ObsidianVoid.copy(alpha = 0.84f))
              .border(1.dp, dotColor.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
              .padding(14.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = if (rtcState.phase == WebRtcPhase.ERROR) Icons.Default.Refresh else Icons.Default.Router,
            contentDescription = null,
            tint = dotColor,
            modifier = Modifier.size(22.dp),
          )
          Text(
            text =
              rtcState.errorMessage
                ?: rtcState.signalingSummary.ifBlank { "${rtcState.phase.label} • ICE ${rtcState.iceConnectionState}" },
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
          )
          if (rtcState.phase == WebRtcPhase.ERROR) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                onClick = { sessionKey += 1 },
                colors = ButtonDefaults.buttonColors(containerColor = OpticalCyan, contentColor = ObsidianVoid),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
              ) {
                Text("Reconnect", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
              }
              Button(
                onClick = { session.restartIce() },
                colors = ButtonDefaults.buttonColors(containerColor = OpticalTeal, contentColor = ObsidianVoid),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
              ) {
                Text("ICE Restart", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
              }
            }
          }
        }
      }
    }

    if (showKeyBar && !compact) {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .background(ElevatedGlassSurface.copy(alpha = 0.95f))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        Icon(Icons.Default.Keyboard, contentDescription = null, tint = OpticalCyan, modifier = Modifier.size(16.dp))
        Box(
          modifier =
            Modifier
              .width(105.dp)
              .height(34.dp)
              .clip(RoundedCornerShape(6.dp))
              .background(ObsidianVoid)
              .border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
              .padding(horizontal = 8.dp),
          contentAlignment = Alignment.CenterStart,
        ) {
          if (softTypeBuffer.isEmpty()) {
            Text("Type text…", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          }
          BasicTextField(
            value = softTypeBuffer,
            onValueChange = { typed ->
              typed.forEach { ch ->
                val (vk, needShift) = ApolloKeyMap.charToWindowsVk(ch)
                if (vk != 0) {
                  var mods = 0
                  if (stickyCtrl) mods = mods or ApolloKeyMap.MOD_CTRL
                  if (stickyAlt) mods = mods or ApolloKeyMap.MOD_ALT
                  if (stickyShift || needShift) mods = mods or ApolloKeyMap.MOD_SHIFT
                  if (needShift) session.sendKey(0xA0, down = true)
                  session.tapKey(vk, mods)
                  if (needShift) session.sendKey(0xA0, down = false)
                }
              }
              softTypeBuffer = ""
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.labelSmall.copy(color = TextPrimary, fontFamily = JetBrainsMonoFamily),
            cursorBrush = SolidColor(OpticalCyan),
            modifier = Modifier.fillMaxWidth(),
          )
        }
        RtcChipButton("Ctrl", active = stickyCtrl, testTag = "rtc_mod_ctrl_${window.id}") {
          stickyCtrl = !stickyCtrl
          session.sendKey(0xA2, down = stickyCtrl)
        }
        RtcChipButton("Alt", active = stickyAlt, testTag = "rtc_mod_alt_${window.id}") {
          stickyAlt = !stickyAlt
          session.sendKey(0xA4, down = stickyAlt)
        }
        RtcChipButton("Shift", active = stickyShift, testTag = "rtc_mod_shift_${window.id}") {
          stickyShift = !stickyShift
          session.sendKey(0xA0, down = stickyShift)
        }
        RtcChipButton("Win", active = false, testTag = "rtc_vk_win_${window.id}") { session.tapKey(0x5B) }
        RtcChipButton("Esc", active = false, testTag = "rtc_vk_esc_${window.id}") { session.tapKey(0x1B) }
        RtcChipButton("Tab", active = false, testTag = "rtc_vk_tab_${window.id}") { session.tapKey(0x09) }
        RtcChipButton("Enter", active = false, testTag = "rtc_vk_enter_${window.id}") { session.tapKey(0x0D) }
        RtcChipButton("Bksp", active = false, testTag = "rtc_vk_bksp_${window.id}") { session.tapKey(0x08) }
        RtcChipButton("PLI", active = false, testTag = "rtc_vk_pli_${window.id}") { session.requestKeyframe() }
      }
    }
  }
}

@Composable
private fun RtcChipButton(
  label: String,
  active: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(6.dp),
    color = if (active) OpticalCyan else OpticalCyan.copy(alpha = 0.12f),
    border = BorderStroke(1.dp, if (active) OpticalCyan else OpticalCyan.copy(alpha = 0.38f)),
    modifier =
      Modifier
        .clip(RoundedCornerShape(6.dp))
        .clickable(onClick = onClick)
        .testTag(testTag),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = if (active) ObsidianVoid else OpticalCyan,
      fontWeight = FontWeight.SemiBold,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}
