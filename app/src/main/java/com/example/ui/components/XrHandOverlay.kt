package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.model.XrHandGesture
import com.example.model.XrHandState
import com.example.ui.theme.DeepSpaceSurface
import com.example.ui.theme.ElevatedGlassSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.HudAmber
import com.example.ui.theme.HudPhosphorGreen
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.OpticalTeal
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlin.math.roundToInt

private val HAND_BONE_PAIRS =
  listOf(
    0 to 1, 1 to 2, 2 to 3, 3 to 4, // Thumb
    0 to 5, 5 to 6, 6 to 7, 7 to 8, // Index
    0 to 9, 9 to 10, 10 to 11, 11 to 12, // Middle
    0 to 13, 13 to 14, 14 to 15, 15 to 16, // Ring
    0 to 17, 17 to 18, 18 to 19, 19 to 20, // Pinky
    5 to 9, 9 to 13, 13 to 17, // Palm arch
  )

@Composable
fun XrHandOverlayCanvas(
  handState: XrHandState,
  showSkeleton: Boolean,
  eyeParallaxOffsetPx: Float = 0f,
  modifier: Modifier = Modifier,
) {
  if (!handState.isTracked) return

  val density = LocalDensity.current
  val pulseAnim = remember { Animatable(0f) }

  LaunchedEffect(handState.clickPulseTick) {
    if (handState.clickPulseTick > 0) {
      pulseAnim.snapTo(0f)
      pulseAnim.animateTo(1f, animationSpec = tween(durationMillis = 320))
    }
  }

  val cursorColor =
    when (handState.gesture) {
      XrHandGesture.PINCH_CLICK,
      XrHandGesture.PINCH_HOLD -> OpticalTeal
      XrHandGesture.MIDDLE_PINCH -> HudAmber
      XrHandGesture.OPEN_PALM -> HudAmber
      XrHandGesture.FIST_GRAB -> HudPhosphorGreen
      else -> OpticalCyan
    }

  Box(modifier = modifier.fillMaxSize()) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val w = size.width
      val h = size.height

      // 1. Subtle 21-joint luminous hand skeleton
      if (showSkeleton && handState.landmarks.size >= 21) {
        val pts =
          handState.landmarks.map { lm ->
            Offset(lm.x * w + eyeParallaxOffsetPx, lm.y * h)
          }

        HAND_BONE_PAIRS.forEach { (a, b) ->
          drawLine(
            color = OpticalCyan.copy(alpha = 0.34f),
            start = pts[a],
            end = pts[b],
            strokeWidth = with(density) { 1.6.dp.toPx() },
            cap = StrokeCap.Round,
          )
        }

        // Pinch bridge beam connecting thumb tip (4) and index tip (8)
        drawLine(
          color = cursorColor.copy(alpha = 0.5f + handState.pinchProgress * 0.45f),
          start = pts[4],
          end = pts[8],
          strokeWidth = with(density) { (1.5f + handState.pinchProgress * 1.5f).dp.toPx() },
          cap = StrokeCap.Round,
        )

        pts.forEachIndexed { index, pt ->
          val isPinchFinger = index == 4 || index == 8
          val isTip = index == 4 || index == 8 || index == 12 || index == 16 || index == 20
          val radiusPx =
            with(density) {
              when {
                isPinchFinger -> 4.5.dp.toPx()
                isTip -> 3.2.dp.toPx()
                else -> 2.dp.toPx()
              }
            }
          drawCircle(
            color = if (isPinchFinger) cursorColor else OpticalCyan.copy(alpha = 0.65f),
            radius = radiusPx,
            center = pt,
          )
        }
      }

      // 2. XR Cursor hanging between thumb & index finger
      val cx = handState.cursorNorm.x * w + eyeParallaxOffsetPx
      val cy = handState.cursorNorm.y * h
      val center = Offset(cx, cy)

      val maxRadius = with(density) { 21.dp.toPx() }
      val minRadius = with(density) { 8.5.dp.toPx() }
      val outerRadius = maxRadius - (maxRadius - minRadius) * handState.pinchProgress

      // Outer contracting XR reticle halo
      drawCircle(
        color = cursorColor.copy(alpha = 0.20f),
        radius = outerRadius + with(density) { 4.dp.toPx() },
        center = center,
      )
      drawCircle(
        color = cursorColor,
        radius = outerRadius,
        center = center,
        style = Stroke(width = with(density) { (2f + handState.pinchProgress * 1.2f).dp.toPx() }),
      )

      // Inner cursor dot
      val innerRadius =
        with(density) {
          if (handState.isPinching) 5.5.dp.toPx() else 3.2.dp.toPx()
        }
      drawCircle(
        color = if (handState.isPinching) Color.White else cursorColor,
        radius = innerRadius,
        center = center,
      )

      // Click pulse ripple
      if (pulseAnim.value > 0f && pulseAnim.value < 1f) {
        val rippleR = outerRadius + pulseAnim.value * with(density) { 28.dp.toPx() }
        drawCircle(
          color = cursorColor.copy(alpha = (1f - pulseAnim.value) * 0.85f),
          radius = rippleR,
          center = center,
          style = Stroke(width = with(density) { 2.dp.toPx() }),
        )
      }

      // Open Palm dwell arc
      if (handState.palmDwellProgress > 0.05f) {
        val arcR = with(density) { 28.dp.toPx() }
        drawArc(
          color = HudAmber,
          startAngle = -90f,
          sweepAngle = 360f * handState.palmDwellProgress,
          useCenter = false,
          topLeft = Offset(cx - arcR, cy - arcR),
          size = Size(arcR * 2f, arcR * 2f),
          style = Stroke(width = with(density) { 3.dp.toPx() }, cap = StrokeCap.Round),
        )
      }
    }
  }
}

@Composable
fun XrCursorLabelOverlay(
  handState: XrHandState,
  viewportWidthPx: Float,
  viewportHeightPx: Float,
  eyeParallaxOffsetPx: Float = 0f,
) {
  if (!handState.isTracked || handState.gesture == XrHandGesture.NONE) return
  if (handState.gesture == XrHandGesture.HOVER) return

  val badgeColor =
    when (handState.gesture) {
      XrHandGesture.PINCH_CLICK,
      XrHandGesture.PINCH_HOLD -> OpticalTeal
      XrHandGesture.MIDDLE_PINCH,
      XrHandGesture.OPEN_PALM -> HudAmber
      XrHandGesture.FIST_GRAB -> HudPhosphorGreen
      else -> OpticalCyan
    }

  val px = (handState.cursorNorm.x * viewportWidthPx + eyeParallaxOffsetPx - 42f).roundToInt()
  val py = (handState.cursorNorm.y * viewportHeightPx + 58f).roundToInt()

  Surface(
    shape = RoundedCornerShape(999.dp),
    color = DeepSpaceSurface.copy(alpha = 0.90f),
    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.75f)),
    modifier = Modifier.offset { IntOffset(px, py) }.zIndex(99f),
  ) {
    Text(
      text = handState.gesture.label,
      style = MaterialTheme.typography.labelSmall,
      color = badgeColor,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
    )
  }
}

@Composable
fun XrQuickGestureMenu(
  onRecenter: () -> Unit,
  onOpenVnc: () -> Unit,
  onCycleOpticalMode: () -> Unit,
  onToggleChrome: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = DeepSpaceSurface.copy(alpha = 0.94f),
    border = BorderStroke(1.5.dp, OpticalCyan.copy(alpha = 0.75f)),
    shadowElevation = 16.dp,
    modifier = modifier.padding(16.dp).zIndex(120f).testTag("xr_quick_gesture_menu"),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Default.PanTool,
            contentDescription = null,
            tint = HudAmber,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(8.dp))
          Text(
            text = "XR Gesture Menu",
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
          )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Default.Close, contentDescription = "Close XR menu", tint = TextSecondary)
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuickMenuTile(
          icon = Icons.Default.MyLocation,
          label = "Recenter",
          accent = OpticalCyan,
          modifier = Modifier.weight(1f),
          onClick = {
            onRecenter()
            onDismiss()
          },
        )
        QuickMenuTile(
          icon = Icons.Default.Computer,
          label = "+ VNC",
          accent = OpticalTeal,
          modifier = Modifier.weight(1f),
          onClick = {
            onOpenVnc()
            onDismiss()
          },
        )
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuickMenuTile(
          icon = Icons.Default.Flip,
          label = "Cycle Mode",
          accent = HudAmber,
          modifier = Modifier.weight(1f),
          onClick = {
            onCycleOpticalMode()
            onDismiss()
          },
        )
        QuickMenuTile(
          icon = Icons.Default.Visibility,
          label = "Toggle HUD",
          accent = HudPhosphorGreen,
          modifier = Modifier.weight(1f),
          onClick = {
            onToggleChrome()
            onDismiss()
          },
        )
      }
    }
  }
}

@Composable
private fun QuickMenuTile(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  accent: Color,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = ElevatedGlassSurface,
    border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
    modifier =
      modifier
        .height(54.dp)
        .clip(RoundedCornerShape(12.dp))
        .clickable(onClick = onClick),
  ) {
    Row(
      modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(6.dp))
      Text(label, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
    }
  }
}

/**
 * Optional interactive XR Hand Simulator Pad so gestures can also be tested directly
 * in an emulator or when no physical hand is in front of the camera.
 */
@Composable
fun XrHandSimulatorPad(
  onUpdateSim: (active: Boolean, cx: Float, cy: Float, pinch: Float, override: XrHandGesture) -> Unit,
  onTriggerMenu: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var simX by remember { mutableFloatStateOf(0.5f) }
  var simY by remember { mutableFloatStateOf(0.45f) }
  var pendingTap by remember { androidx.compose.runtime.mutableStateOf(false) }

  LaunchedEffect(pendingTap) {
    if (pendingTap) {
      onUpdateSim(true, simX, simY, 1f, XrHandGesture.PINCH_CLICK)
      kotlinx.coroutines.delay(130L)
      onUpdateSim(true, simX, simY, 0f, XrHandGesture.HOVER)
      pendingTap = false
    }
  }

  Surface(
    shape = RoundedCornerShape(16.dp),
    color = DeepSpaceSurface.copy(alpha = 0.90f),
    border = BorderStroke(1.dp, OpticalTeal.copy(alpha = 0.6f)),
    modifier = modifier.width(240.dp).padding(8.dp).zIndex(110f).testTag("xr_hand_sim_pad"),
  ) {
    Column(
      modifier = Modifier.padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            Icons.Default.TouchApp,
            contentDescription = null,
            tint = OpticalTeal,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text("XR Hand Test Pad", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
        }
        IconButton(
          onClick = {
            onUpdateSim(false, simX, simY, 0f, XrHandGesture.NONE)
            onClose()
          },
          modifier = Modifier.size(32.dp),
        ) {
          Icon(Icons.Default.Close, contentDescription = "Close Hand Simulator", tint = SignalCoral, modifier = Modifier.size(16.dp))
        }
      }

      // Drag trackpad area to position simulated hand cursor
      Box(
        modifier =
          Modifier
            .fillMaxWidth()
            .height(74.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianVoid)
            .pointerInput(Unit) {
              detectDragGestures(
                onDragStart = {
                  onUpdateSim(true, simX, simY, 0f, XrHandGesture.HOVER)
                },
                onDrag = { change, drag ->
                  change.consume()
                  simX = (simX + drag.x / size.width.toFloat()).coerceIn(0.05f, 0.95f)
                  simY = (simY + drag.y / size.height.toFloat()).coerceIn(0.08f, 0.92f)
                  onUpdateSim(true, simX, simY, 0f, XrHandGesture.HOVER)
                },
              )
            },
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "Drag here to move XR cursor",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
        )
      }

      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SimGestureChip(
          label = "Pinch Click",
          accent = OpticalTeal,
          modifier = Modifier.weight(1f),
          onClick = { pendingTap = true },
        )
        SimGestureChip(
          label = "Hold Pinch",
          accent = OpticalCyan,
          modifier = Modifier.weight(1f),
          onClick = {
            onUpdateSim(true, simX, simY, 1f, XrHandGesture.PINCH_HOLD)
          },
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SimGestureChip(
          label = "Alt Pinch",
          accent = HudAmber,
          modifier = Modifier.weight(1f),
          onClick = {
            onUpdateSim(true, simX, simY, 0.2f, XrHandGesture.MIDDLE_PINCH)
          },
        )
        SimGestureChip(
          label = "Palm Menu",
          accent = HudPhosphorGreen,
          modifier = Modifier.weight(1f),
          onClick = {
            onUpdateSim(true, simX, simY, 0f, XrHandGesture.OPEN_PALM)
            onTriggerMenu()
          },
        )
      }
    }
  }
}

@Composable
private fun SimGestureChip(
  label: String,
  accent: Color,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(8.dp),
    color = ElevatedGlassSurface,
    border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
    modifier =
      modifier
        .height(48.dp)
        .clip(RoundedCornerShape(8.dp))
        .clickable(onClick = onClick),
  ) {
    Box(contentAlignment = Alignment.Center) {
      Text(label, style = MaterialTheme.typography.labelSmall, color = accent)
    }
  }
}
