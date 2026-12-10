package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PanoramaHorizontal
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.ScreenLockRotation
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AnchorMode
import com.example.model.OpticalMode
import com.example.model.OrientationLockMode
import com.example.model.SpatialPose
import com.example.model.WorkspaceSettings
import com.example.ui.theme.DeepSpaceSurface
import com.example.ui.theme.ElevatedGlassSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.HudAmber
import com.example.ui.theme.HudPhosphorGreen
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.OpticalTeal
import com.example.ui.theme.PureBlackHud
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpticsControlSheet(
  settings: WorkspaceSettings,
  pose: SpatialPose,
  onDismiss: () -> Unit,
  onSelectMode: (OpticalMode) -> Unit,
  onSetReflection: (flipX: Boolean, flipY: Boolean) -> Unit,
  onSetAnchorMode: (AnchorMode) -> Unit,
  onSetOrientationLockMode: (OrientationLockMode) -> Unit,
  onUpdateSettings: (WorkspaceSettings.() -> WorkspaceSettings) -> Unit,
  onOpenHandTestPad: () -> Unit,
  onAnchorAllHere: () -> Unit,
  onRecenter: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = DeepSpaceSurface,
    contentColor = TextPrimary,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text(
        text = "Optics & HUD Calibration",
        style = MaterialTheme.typography.headlineSmall,
        color = TextPrimary,
      )

      // 1. Primary Optical Mode
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "PROJECTION MODE",
          style = MaterialTheme.typography.labelMedium,
          color = OpticalCyan,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          ModeOptionCard(
            title = "Normal AR",
            subtitle = "Passthrough",
            icon = Icons.Default.ViewInAr,
            selected = settings.opticalMode == OpticalMode.NORMAL,
            testTag = "sheet_mode_normal",
            modifier = Modifier.weight(1f),
            onClick = { onSelectMode(OpticalMode.NORMAL) },
          )
          ModeOptionCard(
            title = "HUD Reflect",
            subtitle = "Glass Mirror",
            icon = Icons.Default.Visibility,
            selected = settings.opticalMode == OpticalMode.HUD,
            testTag = "sheet_mode_hud",
            modifier = Modifier.weight(1f),
            onClick = { onSelectMode(OpticalMode.HUD) },
          )
          ModeOptionCard(
            title = "VR Stereo",
            subtitle = "Dual Eye",
            icon = Icons.Default.PanoramaHorizontal,
            selected = settings.opticalMode == OpticalMode.VR,
            testTag = "sheet_mode_vr",
            modifier = Modifier.weight(1f),
            onClick = { onSelectMode(OpticalMode.VR) },
          )
        }
      }

      HorizontalDivider(color = HairlineBorder)

      // 2. Reflection Axes (X-Axis, Y-Axis, Both)
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "OPTICAL AXIS REFLECTION",
          style = MaterialTheme.typography.labelMedium,
          color = HudAmber,
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          AxisPresetChip(
            label = "None",
            selected = !settings.flipXAxis && !settings.flipYAxis,
            testTag = "axis_none",
            modifier = Modifier.weight(1f),
            onClick = { onSetReflection(false, false) },
          )
          AxisPresetChip(
            label = "X-Axis",
            selected = settings.flipXAxis && !settings.flipYAxis,
            testTag = "axis_x",
            modifier = Modifier.weight(1f),
            onClick = { onSetReflection(true, false) },
          )
          AxisPresetChip(
            label = "Y-Axis",
            selected = !settings.flipXAxis && settings.flipYAxis,
            testTag = "axis_y",
            modifier = Modifier.weight(1f),
            onClick = { onSetReflection(false, true) },
          )
          AxisPresetChip(
            label = "Both X+Y",
            selected = settings.flipXAxis && settings.flipYAxis,
            testTag = "axis_both",
            modifier = Modifier.weight(1f),
            onClick = { onSetReflection(true, true) },
          )
        }

        ToggleOptionRow(
          icon = Icons.Default.SwapVert,
          title = "Reflect About X-Axis (Top ↔ Bottom)",
          subtitle = "For laying phone flat under an angled windshield or reflector",
          checked = settings.flipXAxis,
          testTag = "switch_flip_x",
          onCheckedChange = { onSetReflection(it, settings.flipYAxis) },
        )

        ToggleOptionRow(
          icon = Icons.Default.Flip,
          title = "Reflect About Y-Axis (Left ↔ Right)",
          subtitle = "For placing phone beside a vertical mirror or beam splitter",
          checked = settings.flipYAxis,
          testTag = "switch_flip_y",
          onCheckedChange = { onSetReflection(settings.flipXAxis, it) },
        )

        // Live Optical Preview Box
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = PureBlackHud,
          border = BorderStroke(1.dp, HudAmber.copy(alpha = 0.45f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Live Reflection Preview",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
              )
              Text(
                text =
                  when {
                    settings.flipXAxis && settings.flipYAxis -> "Mirrored X + Y (180° Optical)"
                    settings.flipXAxis -> "Mirrored X-Axis (Vertical Flip)"
                    settings.flipYAxis -> "Mirrored Y-Axis (Horizontal Flip)"
                    else -> "Normal Unmirrored Output"
                  },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
            }
            Box(
              modifier =
                Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .background(ElevatedGlassSurface)
                  .border(1.dp, OpticalCyan.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                  .padding(horizontal = 14.dp, vertical = 8.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = "HUD 12:45",
                style = MaterialTheme.typography.labelMedium,
                color = OpticalCyan,
                fontWeight = FontWeight.Bold,
                modifier =
                  Modifier.graphicsLayer {
                    scaleY = if (settings.flipXAxis) -1f else 1f
                    scaleX = if (settings.flipYAxis) -1f else 1f
                  },
              )
            }
          }
        }
      }

      HorizontalDivider(color = HairlineBorder)

      // 3. Screen Orientation & Rotation Lock
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector =
              if (settings.orientationLockMode == OrientationLockMode.AUTO_ROTATE)
                Icons.Default.ScreenRotation
              else Icons.Default.ScreenLockRotation,
            contentDescription = null,
            tint = OpticalCyan,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "SCREEN ORIENTATION",
            style = MaterialTheme.typography.labelMedium,
            color = OpticalCyan,
          )
        }
        Text(
          text = "Auto-rotate is on by default. Lock current orientation or force Landscape for VR headsets.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          OrientationLockMode.entries.forEach { mode ->
            CyanPresetChip(
              label = mode.label,
              selected = settings.orientationLockMode == mode,
              accent = OpticalCyan,
              testTag = "orient_${mode.name.lowercase()}",
              modifier = Modifier.weight(1f),
              onClick = { onSetOrientationLockMode(mode) },
            )
          }
        }
      }

      HorizontalDivider(color = HairlineBorder)

      // 4. 6DoF Spatial Anchoring & Stereo Environment
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "6DoF ANCHORING & STEREO",
          style = MaterialTheme.typography.labelMedium,
          color = OpticalTeal,
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          AnchorMode.entries.forEach { mode ->
            CyanPresetChip(
              label = mode.label,
              selected = settings.anchorMode == mode,
              accent = OpticalTeal,
              testTag = "anchor_${mode.name.lowercase()}",
              modifier = Modifier.weight(1f),
              onClick = { onSetAnchorMode(mode) },
            )
          }
        }

        Surface(
          shape = RoundedCornerShape(10.dp),
          color = ElevatedGlassSurface.copy(alpha = 0.65f),
          border = BorderStroke(1.dp, HairlineBorder),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Text(
              text =
                when (settings.anchorMode) {
                  AnchorMode.WORLD -> "World Anchor: 6DoF room pin (rotation + lateral/depth shift)"
                  AnchorMode.FOLLOW -> "Soft Follow: Keeps windows gently tethered to your gaze"
                  AnchorMode.LOCKED -> "Screen Lock: Stationary HUD overlay with zero drift"
                },
              style = MaterialTheme.typography.bodySmall,
              color = TextPrimary,
            )
            Text(
              text =
                String.format(
                  Locale.US,
                  "%s • Yaw %+.0f° Pit %+.0f° • X%+.2f Y%+.2f Z%+.2fm",
                  if (pose.has6DofAccel) "6DoF Active" else "3DoF Gyro",
                  pose.yawDeg,
                  pose.pitchDeg,
                  pose.txMeters,
                  pose.tyMeters,
                  pose.tzMeters,
                ),
              style = MaterialTheme.typography.labelSmall,
              color = if (pose.has6DofAccel) HudPhosphorGreen else OpticalTeal,
            )
          }
        }

        ToggleOptionRow(
          icon = Icons.Default.Visibility,
          title = "HUD Pure Black Backdrop",
          subtitle = "Hides camera in HUD mode for crisp high-contrast glass reflections",
          checked = settings.hudBlackoutBackdrop,
          testTag = "switch_hud_blackout",
          onCheckedChange = { v -> onUpdateSettings { copy(hudBlackoutBackdrop = v) } },
        )

        ToggleOptionRow(
          icon = Icons.Default.CameraAlt,
          title = "Live Camera Passthrough",
          subtitle = "Stream rear camera environment behind AR and VR Stereo eyes",
          checked = settings.cameraPassthroughEnabled,
          testTag = "switch_camera_passthrough",
          onCheckedChange = { v -> onUpdateSettings { copy(cameraPassthroughEnabled = v) } },
        )

        if (settings.opticalMode == OpticalMode.VR) {
          Column(modifier = Modifier.padding(top = 4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "VR Stereo Eye IPD Separation",
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
              )
              Text(
                text = "${settings.vrIpdOffsetDp.toInt()} dp",
                style = MaterialTheme.typography.labelMedium,
                color = OpticalCyan,
              )
            }
            Slider(
              value = settings.vrIpdOffsetDp,
              onValueChange = { v -> onUpdateSettings { copy(vrIpdOffsetDp = v) } },
              valueRange = 0f..36f,
              colors =
                SliderDefaults.colors(
                  thumbColor = OpticalCyan,
                  activeTrackColor = OpticalCyan,
                ),
            )
          }
        }
      }

      HorizontalDivider(color = HairlineBorder)

      // 4. XR Hand Tracking & Gestures
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "XR HAND TRACKING & GESTURES",
          style = MaterialTheme.typography.labelMedium,
          color = OpticalCyan,
        )

        ToggleOptionRow(
          icon = Icons.Default.PanTool,
          title = "XR Hand & Pinch Tracking",
          subtitle = "Cursor hangs between thumb & index finger; pinch to click & drag",
          checked = settings.handTrackingEnabled,
          testTag = "switch_hand_tracking",
          onCheckedChange = { v -> onUpdateSettings { copy(handTrackingEnabled = v) } },
        )

        ToggleOptionRow(
          icon = Icons.Default.TouchApp,
          title = "Show 21-Joint Hand Skeleton",
          subtitle = "Render translucent optical finger tracking overlay",
          checked = settings.showHandSkeleton,
          testTag = "switch_hand_skeleton",
          onCheckedChange = { v -> onUpdateSettings { copy(showHandSkeleton = v) } },
        )

        ToggleOptionRow(
          icon = Icons.Default.CameraAlt,
          title = "Front-Camera Hands in HUD Mode",
          subtitle = "Track hand gestures over the screen even when HUD backdrop is black",
          checked = settings.hudFrontCameraHands,
          testTag = "switch_hud_front_hands",
          onCheckedChange = { v -> onUpdateSettings { copy(hudFrontCameraHands = v) } },
        )

        Surface(
          shape = RoundedCornerShape(12.dp),
          color = ElevatedGlassSurface.copy(alpha = 0.72f),
          border = BorderStroke(1.dp, HairlineBorder),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
              text = "Default XR Gestures",
              style = MaterialTheme.typography.titleSmall,
              color = OpticalTeal,
            )
            Text(
              text = "• Reach Out: Cursor hovers between thumb & index finger",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            Text(
              text = "• Pinch & Release: Click UI, buttons & VNC browser",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            Text(
              text = "• Pinch & Hold: Drag spatial windows or scroll content",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            Text(
              text = "• Middle Pinch: Pin active window to gaze",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            Text(
              text = "• Fist: Shift/pan active window  • Open Palm (hold): XR Menu",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            Spacer(Modifier.height(4.dp))
            Button(
              onClick = {
                onOpenHandTestPad()
                onDismiss()
              },
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_open_hand_sim"),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = OpticalTeal.copy(alpha = 0.22f),
                  contentColor = OpticalTeal,
                ),
              shape = RoundedCornerShape(10.dp),
            ) {
              Icon(Icons.Default.TouchApp, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("Open XR Hand Gesture Test Pad", fontWeight = FontWeight.SemiBold)
            }
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = {
            onAnchorAllHere()
            onDismiss()
          },
          modifier = Modifier.weight(1f).height(48.dp).testTag("sheet_anchor_all_btn"),
          colors = ButtonDefaults.buttonColors(containerColor = OpticalTeal, contentColor = ObsidianVoid),
          shape = RoundedCornerShape(12.dp),
        ) {
          Icon(Icons.Default.PushPin, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Anchor Here", fontWeight = FontWeight.SemiBold)
        }

        Button(
          onClick = {
            onRecenter()
            onDismiss()
          },
          modifier = Modifier.weight(1f).height(48.dp).testTag("sheet_recenter_btn"),
          colors = ButtonDefaults.buttonColors(containerColor = OpticalCyan, contentColor = ObsidianVoid),
          shape = RoundedCornerShape(12.dp),
        ) {
          Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Recenter 6DoF", fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}

@Composable
private fun ModeOptionCard(
  title: String,
  subtitle: String,
  icon: ImageVector,
  selected: Boolean,
  testTag: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  Surface(
    modifier =
      modifier
        .clip(RoundedCornerShape(12.dp))
        .clickable(onClick = onClick)
        .testTag(testTag),
    color = if (selected) OpticalCyan.copy(alpha = 0.16f) else ElevatedGlassSurface,
    border =
      BorderStroke(
        width = if (selected) 1.5.dp else 1.dp,
        color = if (selected) OpticalCyan else HairlineBorder,
      ),
    shape = RoundedCornerShape(12.dp),
  ) {
    Column(
      modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = title,
        tint = if (selected) OpticalCyan else TextSecondary,
        modifier = Modifier.size(22.dp),
      )
      Spacer(Modifier.height(6.dp))
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = if (selected) TextPrimary else TextSecondary,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
      )
    }
  }
}

@Composable
private fun CyanPresetChip(
  label: String,
  selected: Boolean,
  accent: Color,
  testTag: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
      )
    },
    modifier = modifier.testTag(testTag),
    colors =
      FilterChipDefaults.filterChipColors(
        selectedContainerColor = accent.copy(alpha = 0.22f),
        selectedLabelColor = accent,
        containerColor = ElevatedGlassSurface,
        labelColor = TextSecondary,
      ),
    border =
      FilterChipDefaults.filterChipBorder(
        enabled = true,
        selected = selected,
        borderColor = HairlineBorder,
        selectedBorderColor = accent,
      ),
  )
}

@Composable
private fun AxisPresetChip(
  label: String,
  selected: Boolean,
  testTag: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
      )
    },
    modifier = modifier.testTag(testTag),
    colors =
      FilterChipDefaults.filterChipColors(
        selectedContainerColor = HudAmber.copy(alpha = 0.22f),
        selectedLabelColor = HudAmber,
        containerColor = ElevatedGlassSurface,
        labelColor = TextSecondary,
      ),
    border =
      FilterChipDefaults.filterChipBorder(
        enabled = true,
        selected = selected,
        borderColor = HairlineBorder,
        selectedBorderColor = HudAmber,
      ),
  )
}

@Composable
private fun ToggleOptionRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  checked: Boolean,
  testTag: String,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(ElevatedGlassSurface.copy(alpha = 0.65f))
        .clickable { onCheckedChange(!checked) }
        .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (checked) OpticalCyan else TextSecondary,
      modifier = Modifier.size(20.dp),
    )
    Spacer(Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
      Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
    Spacer(Modifier.width(8.dp))
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier.testTag(testTag),
      colors =
        SwitchDefaults.colors(
          checkedThumbColor = ObsidianVoid,
          checkedTrackColor = OpticalCyan,
          uncheckedTrackColor = Color(0xFF1E293B),
        ),
    )
  }
}
