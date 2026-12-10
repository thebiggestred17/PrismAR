package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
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
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.apollo.ApolloCertIdentity
import com.example.apollo.ApolloKeyMap
import com.example.apollo.ApolloStreamPhase
import com.example.apollo.ApolloStreamSession
import com.example.model.SpatialWindow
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.hypot

/** Holds live TextureView + ApolloStreamSession references so VR mode mirrors live streams to the right eye. */
class SpatialStreamTextureRegistry {
  val textures = mutableStateMapOf<String, TextureView>()
}

@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun ApolloStreamWindowContent(
  window: SpatialWindow,
  compact: Boolean,
  isMirrorEye: Boolean,
  streamRegistry: SpatialStreamTextureRegistry,
  onPairHostRequest: () -> Unit = {},
) {
  if (isMirrorEye) {
    MirroredStreamTextureView(sourceTexture = streamRegistry.textures[window.id])
    return
  }

  val context = LocalContext.current
  var sessionKey by remember(window.id, window.reloadNonce) { mutableIntStateOf(window.reloadNonce) }
  val identity = remember(context, sessionKey) { ApolloCertIdentity.getOrCreate(context) }
  val session =
    remember(window.id, window.vncHost, window.apolloAppId, sessionKey) {
      ApolloStreamSession(
        identity = identity,
        host = window.vncHost,
        httpsPort = window.apolloHttpsPort,
        appId = window.apolloAppId,
        width = window.apolloStreamWidth,
        height = window.apolloStreamHeight,
        fps = window.apolloStreamFps,
      )
    }

  val streamState by session.state.collectAsStateWithLifecycle()
  val latestInteractionLocked by rememberUpdatedState(window.interactionLockedToContent)

  var showKeyBar by remember(window.id) { mutableStateOf(false) }
  var trackpadMode by remember(window.id) { mutableStateOf(false) }
  var touchMouseButton by remember(window.id) { mutableIntStateOf(1) } // 1=L, 2=M, 3=R
  var stickyCtrl by remember(window.id) { mutableStateOf(false) }
  var stickyAlt by remember(window.id) { mutableStateOf(false) }
  var stickyShift by remember(window.id) { mutableStateOf(false) }
  var softTypeBuffer by remember(window.id) { mutableStateOf("") }

  var cursorX by remember(window.id) { mutableFloatStateOf(window.apolloStreamWidth / 2f) }
  var cursorY by remember(window.id) { mutableFloatStateOf(window.apolloStreamHeight / 2f) }

  LaunchedEffect(session) {
    session.start()
  }

  DisposableEffect(session) {
    onDispose {
      streamRegistry.textures.remove(window.id)
      session.stop(cancelRemoteSession = false)
    }
  }

  val dotColor =
    when (streamState.phase) {
      ApolloStreamPhase.STREAMING -> HudPhosphorGreen
      ApolloStreamPhase.ERROR -> SignalCoral
      else -> HudAmber
    }

  Column(modifier = Modifier.fillMaxSize().background(ObsidianVoid)) {
    // Compact Control & Input Mode Strip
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
        Text(
          text =
            if (streamState.phase == ApolloStreamPhase.STREAMING) {
              val ctrl = if (streamState.enetConnected) "Ctrl✓" else "Ctrl…"
              "${window.apolloAppTitle.ifBlank { "Apollo" }} • $ctrl • ${streamState.framesDecoded}f"
            } else {
              streamState.phase.label
            },
          style = MaterialTheme.typography.labelSmall,
          color = dotColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(4.dp))
        StreamChipButton(
          label =
            when (touchMouseButton) {
              3 -> "R-Click"
              2 -> "M-Click"
              else -> "L-Click"
            },
          active = touchMouseButton != 1,
          testTag = "stream_mouse_btn_${window.id}",
          onClick = {
            touchMouseButton =
              when (touchMouseButton) {
                1 -> 3
                3 -> 2
                else -> 1
              }
          },
        )
        StreamChipButton(
          label = if (trackpadMode) "Pad:ON" else "Pad",
          active = trackpadMode,
          testTag = "stream_pad_btn_${window.id}",
          onClick = { trackpadMode = !trackpadMode },
        )
        StreamChipButton(
          label = "Keys",
          active = showKeyBar,
          testTag = "stream_keys_btn_${window.id}",
          onClick = { showKeyBar = !showKeyBar },
        )
        StreamChipButton(
          label = "IDR",
          active = false,
          testTag = "stream_idr_btn_${window.id}",
          onClick = { session.requestIdrFrame() },
        )
        StreamChipButton(
          label = "Retry",
          active = false,
          testTag = "stream_retry_btn_${window.id}",
          onClick = { sessionKey += 1 },
        )
      }
    }

    // Video Surface + Hardware Mouse/Keyboard Input Overlay
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      key(session) {
        AndroidView(
        factory = { ctx ->
          var surfaceRef: Surface? = null
          var lastX = 0f
          var lastY = 0f
          var dragDist = 0f

          TextureView(ctx).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            isOpaque = true
            streamRegistry.textures[window.id] = this

            surfaceTextureListener =
              object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                  val s = Surface(st)
                  surfaceRef = s
                  session.attachSurface(s)
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                  session.attachSurface(null)
                  surfaceRef?.release()
                  surfaceRef = null
                  return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
              }

            // Hardware mouse hover & scroll wheel support
            setOnGenericMotionListener { v, ev ->
              val isMouse = ev.isFromSource(InputDevice.SOURCE_MOUSE)
              if (!isMouse) return@setOnGenericMotionListener false
              val w = v.width.coerceAtLeast(1).toFloat()
              val h = v.height.coerceAtLeast(1).toFloat()
              val sx = ((ev.x / w) * streamState.width).toInt().coerceIn(0, streamState.width)
              val sy = ((ev.y / h) * streamState.height).toInt().coerceIn(0, streamState.height)

              when (ev.actionMasked) {
                MotionEvent.ACTION_HOVER_MOVE -> {
                  session.sendMouseAbsolute(sx, sy, streamState.width, streamState.height)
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

            // Touch, trackpad, & hardware mouse clicks/drags
            setOnTouchListener { v, ev ->
              if (!latestInteractionLocked) return@setOnTouchListener false
              v.requestFocus()
              val isHwMouse = ev.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
              val vw = v.width.coerceAtLeast(1).toFloat()
              val vh = v.height.coerceAtLeast(1).toFloat()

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
                    val scale = (streamState.width / vw).coerceAtLeast(1.2f)
                    cursorX = (cursorX + dx * scale).coerceIn(0f, streamState.width.toFloat())
                    cursorY = (cursorY + dy * scale).coerceIn(0f, streamState.height.toFloat())
                    session.sendMouseAbsolute(
                      cursorX.toInt(),
                      cursorY.toInt(),
                      streamState.width,
                      streamState.height,
                    )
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

              val sx = ((ev.x / vw) * streamState.width).toInt().coerceIn(0, streamState.width)
              val sy = ((ev.y / vh) * streamState.height).toInt().coerceIn(0, streamState.height)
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
                  session.sendMouseAbsolute(sx, sy, streamState.width, streamState.height)
                  session.sendMouseButton(activeBtn, down = true)
                }
                MotionEvent.ACTION_MOVE -> {
                  session.sendMouseAbsolute(sx, sy, streamState.width, streamState.height)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                  session.sendMouseAbsolute(sx, sy, streamState.width, streamState.height)
                  session.sendMouseButton(activeBtn, down = false)
                }
              }
              true
            }

            // Hardware physical keyboard forwarding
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
        modifier = Modifier.fillMaxSize(),
      )
      }

      // Overlay for connecting / error feedback
      if (streamState.phase != ApolloStreamPhase.STREAMING || streamState.framesDecoded == 0L) {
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
            imageVector = if (streamState.phase == ApolloStreamPhase.ERROR) Icons.Default.Refresh else Icons.Default.Mouse,
            contentDescription = null,
            tint = dotColor,
            modifier = Modifier.size(22.dp),
          )
          Text(
            text =
              streamState.errorMessage
                ?: if (streamState.phase == ApolloStreamPhase.STREAMING) {
                  val ctrlState = if (streamState.enetConnected) "ENet OK" else "ENet handshaking"
                  "$ctrlState • ${streamState.packetsReceived} video pkts • Waiting for IDR keyframe…"
                } else {
                  "${streamState.phase.label} (${window.vncHost})"
                },
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
          )
          if (streamState.phase == ApolloStreamPhase.ERROR) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                onClick = { sessionKey += 1 },
                colors = ButtonDefaults.buttonColors(containerColor = OpticalCyan, contentColor = ObsidianVoid),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
              ) {
                Text("Reconnect", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
              }
              if (streamState.errorMessage?.contains("pair", ignoreCase = true) == true) {
                Button(
                  onClick = onPairHostRequest,
                  colors = ButtonDefaults.buttonColors(containerColor = OpticalTeal, contentColor = ObsidianVoid),
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                  Text("Pair Apollo", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
              }
            }
          }
        }
      }
    }

    // Virtual Keyboard & Sticky Modifier Bar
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

        StreamChipButton("Ctrl", active = stickyCtrl, testTag = "stream_mod_ctrl_${window.id}") {
          stickyCtrl = !stickyCtrl
          session.sendKey(0xA2, down = stickyCtrl)
        }
        StreamChipButton("Alt", active = stickyAlt, testTag = "stream_mod_alt_${window.id}") {
          stickyAlt = !stickyAlt
          session.sendKey(0xA4, down = stickyAlt)
        }
        StreamChipButton("Shift", active = stickyShift, testTag = "stream_mod_shift_${window.id}") {
          stickyShift = !stickyShift
          session.sendKey(0xA0, down = stickyShift)
        }
        StreamChipButton("Win", active = false, testTag = "stream_vk_win_${window.id}") {
          session.tapKey(0x5B)
        }
        StreamChipButton("Esc", active = false, testTag = "stream_vk_esc_${window.id}") {
          session.tapKey(0x1B)
        }
        StreamChipButton("Tab", active = false, testTag = "stream_vk_tab_${window.id}") {
          session.tapKey(0x09)
        }
        StreamChipButton("Enter", active = false, testTag = "stream_vk_enter_${window.id}") {
          session.tapKey(0x0D)
        }
        StreamChipButton("Bksp", active = false, testTag = "stream_vk_bksp_${window.id}") {
          session.tapKey(0x08)
        }
        StreamChipButton("Del", active = false, testTag = "stream_vk_del_${window.id}") {
          session.tapKey(0x2E)
        }
        StreamChipButton("Ctrl+Alt+Del", active = false, testTag = "stream_vk_cad_${window.id}") {
          session.sendKey(0xA2, true)
          session.sendKey(0xA4, true)
          session.sendKey(0x2E, true)
          session.sendKey(0x2E, false)
          session.sendKey(0xA4, false)
          session.sendKey(0xA2, false)
        }
      }
    }
  }
}

@Composable
private fun StreamChipButton(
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

@Composable
internal fun MirroredStreamTextureView(sourceTexture: TextureView?) {
  var mirrorRef by remember { mutableStateOf<StreamMirrorCanvasView?>(null) }

  AndroidView(
    factory = { ctx -> StreamMirrorCanvasView(ctx).also { mirrorRef = it } },
    modifier = Modifier.fillMaxSize().background(ObsidianVoid),
  )

  LaunchedEffect(sourceTexture, mirrorRef) {
    val target = mirrorRef ?: return@LaunchedEffect
    while (isActive) {
      target.sourceView = sourceTexture
      target.invalidate()
      delay(33L)
    }
  }
}

private class StreamMirrorCanvasView(context: Context) : View(context) {
  var sourceView: TextureView? = null
  private val dstRect = Rect()

  override fun onDraw(canvas: AndroidCanvas) {
    super.onDraw(canvas)
    val src = sourceView ?: return
    val bmp = runCatching { src.bitmap }.getOrNull() ?: return
    try {
      dstRect.set(0, 0, width, height)
      canvas.drawBitmap(bmp, null, dstRect, null)
    } finally {
      bmp.recycle()
    }
  }
}
