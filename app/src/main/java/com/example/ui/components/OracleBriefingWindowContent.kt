package com.example.ui.components

import android.content.Context
import android.os.BatteryManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.SpatialPose
import com.example.model.SpatialWindow
import com.example.model.WindowKind
import com.example.model.WorkspaceSettings
import com.example.ui.theme.OracleOnPrimaryContainer
import com.example.ui.theme.OracleOnSurface
import com.example.ui.theme.OracleOnSurfaceMuted
import com.example.ui.theme.OracleOutlineText
import com.example.ui.theme.OracleOutlineVariant
import com.example.ui.theme.OraclePrimary
import com.example.ui.theme.OraclePrimaryContainer
import com.example.ui.theme.OracleSecondary
import com.example.ui.theme.OracleSurface
import com.example.ui.theme.OracleSurfaceCard
import com.example.ui.theme.OracleSurfaceHigh
import com.example.ui.theme.OracleSurfaceLow
import com.example.ui.theme.OracleSurfaceLowest
import com.example.ui.theme.PtSansCaptionFamily
import com.example.ui.theme.SplineSansMonoFamily
import com.example.ui.theme.TitilliumWebFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun OracleBriefingWindowContent(
  pose: SpatialPose,
  settings: WorkspaceSettings,
  windows: List<SpatialWindow>,
  briefingConfirmed: Boolean,
  compact: Boolean,
  readOnly: Boolean,
  onConfirmSync: () -> Unit,
  onToggleStealth: () -> Unit,
  onOpenDetectiveScan: () -> Unit,
  onOpenLauncher: () -> Unit,
  onOpenVoiceHud: () -> Unit,
  onSubmitPrompt: (String) -> Unit,
) {
  val context = LocalContext.current
  var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
  var batteryPct by remember { mutableIntStateOf(readBatteryPercent(context)) }
  var promptInput by remember { mutableStateOf("") }

  LaunchedEffect(Unit) {
    while (isActive) {
      nowMillis = System.currentTimeMillis()
      batteryPct = readBatteryPercent(context)
      delay(5000L)
    }
  }

  val clockText = remember(nowMillis) {
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis))
  }
  val timeGreeting = remember(nowMillis) {
    val hour = Calendar.getInstance().apply { timeInMillis = nowMillis }.get(Calendar.HOUR_OF_DAY)
    when {
      hour < 12 -> "Morning, Operator."
      hour < 17 -> "Afternoon, Operator."
      else -> "Evening, Operator."
    }
  }

  val remoteNodes = windows.filter {
    it.kind == WindowKind.APOLLO_ARTEMIS ||
      it.kind == WindowKind.APOLLO_STREAM ||
      it.kind == WindowKind.VNC_BROWSER ||
      it.kind == WindowKind.WEBRTC_STREAM
  }
  val dofMode = if (pose.has6DofAccel) "6DoF IMU" else if (pose.hasSensor) "3DoF GYRO" else "STATIC"
  val linkHealth = if (pose.hasSensor) "98.4%" else "86.0%"

  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .background(OracleSurface)
  ) {
    // Tactical Header Bar
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .background(OracleSurfaceLowest)
          .border(BorderStroke(0.5.dp, OracleOutlineVariant))
          .padding(horizontal = 12.dp, vertical = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(
          modifier =
            Modifier
              .size(7.dp)
              .clip(CircleShape)
              .background(if (settings.stealthModeEnabled) OracleSecondary else OraclePrimaryContainer)
        )
        Text(
          text =
            if (settings.stealthModeEnabled) "ORACLE // STEALTH"
            else "ORACLE // LINK $linkHealth",
          fontFamily = SplineSansMonoFamily,
          fontWeight = FontWeight.Medium,
          fontSize = 10.sp,
          letterSpacing = 0.6.sp,
          color = if (settings.stealthModeEnabled) OracleSecondary else OraclePrimary,
        )
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = clockText,
          fontFamily = SplineSansMonoFamily,
          fontSize = 10.sp,
          color = OracleOnSurfaceMuted,
        )
        Icon(
          imageVector = Icons.Default.Shield,
          contentDescription = "Encrypted link",
          tint = OraclePrimary,
          modifier = Modifier.size(13.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Default.BatteryStd,
            contentDescription = "Battery $batteryPct%",
            tint = OracleOnSurfaceMuted,
            modifier = Modifier.size(13.dp),
          )
          if (batteryPct >= 0) {
            Text(
              text = "$batteryPct%",
              fontFamily = SplineSansMonoFamily,
              fontSize = 9.sp,
              color = OracleOnSurfaceMuted,
            )
          }
        }
      }
    }

    // Scrollable Briefing Content
    Column(
      modifier =
        Modifier
          .weight(1f)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Tactical Greeting & Live Summary
      Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
          text = "TACTICAL BRIEFING // ${settings.opticalMode.label} OPTICS",
          fontFamily = SplineSansMonoFamily,
          fontSize = 10.sp,
          letterSpacing = 0.6.sp,
          color = OracleSecondary,
        )
        Text(
          text = timeGreeting,
          fontFamily = TitilliumWebFamily,
          fontWeight = FontWeight.Bold,
          fontSize = if (compact) 20.sp else 24.sp,
          color = OracleOnSurface,
        )
        Text(
          text = "${windows.size} active spatial windows (${remoteNodes.size} stream nodes) tracking under $dofMode telemetry.",
          fontFamily = PtSansCaptionFamily,
          fontSize = 12.sp,
          lineHeight = 16.sp,
          color = OracleOnSurfaceMuted,
        )
      }

      // Priority Briefings Section
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Bottom,
        ) {
          Text(
            text = "Priority Briefings",
            fontFamily = TitilliumWebFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            color = OracleOnSurface,
          )
          Text(
            text = "3 ACTIVE",
            fontFamily = SplineSansMonoFamily,
            fontSize = 10.sp,
            color = OracleOutlineText,
          )
        }

        // Card 1: Optical & Telemetry Sync
        Surface(
          shape = RoundedCornerShape(6.dp),
          color = OracleSurfaceCard,
          border = BorderStroke(1.dp, OracleOutlineVariant),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Optical & Spatial Sync",
                fontFamily = TitilliumWebFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = OracleOnSurface,
              )
              Text(
                text = clockText,
                fontFamily = SplineSansMonoFamily,
                fontSize = 10.sp,
                color = OraclePrimary,
              )
            }
            Text(
              text =
                if (briefingConfirmed) "HUD reflection calibration and sensor horizon confirmed for this session."
                else "Verify optical reflection (${settings.opticalMode.label}) and 6DoF origin alignment before engaging streams.",
              fontFamily = PtSansCaptionFamily,
              fontSize = 12.sp,
              lineHeight = 16.sp,
              color = OracleOnSurfaceMuted,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = if (briefingConfirmed) "STATUS // CONFIRMED" else "HUD // CALIBRATION",
                fontFamily = SplineSansMonoFamily,
                fontSize = 10.sp,
                color = if (briefingConfirmed) OraclePrimary else OracleOutlineText,
              )
              Button(
                onClick = onConfirmSync,
                enabled = !readOnly && !briefingConfirmed,
                shape = RoundedCornerShape(4.dp),
                colors =
                  ButtonDefaults.buttonColors(
                    containerColor = if (briefingConfirmed) OracleSurfaceHigh else OraclePrimaryContainer,
                    contentColor = if (briefingConfirmed) OraclePrimary else OracleOnPrimaryContainer,
                    disabledContainerColor = OracleSurfaceHigh,
                    disabledContentColor = OraclePrimary,
                  ),
                modifier = Modifier.height(36.dp).testTag("btn_oracle_confirm_briefing"),
              ) {
                if (briefingConfirmed) {
                  Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                  Spacer(Modifier.width(4.dp))
                }
                Text(
                  text = if (briefingConfirmed) "Confirmed" else "Confirm Sync",
                  fontFamily = TitilliumWebFamily,
                  fontWeight = FontWeight.SemiBold,
                  fontSize = 12.sp,
                )
              }
            }
          }
        }

        // Card 2: Spatial Link Advisory
        Surface(
          shape = RoundedCornerShape(6.dp),
          color = OracleSurfaceCard,
          border = BorderStroke(1.dp, OracleOutlineVariant),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "Spatial Stream Relay",
                fontFamily = TitilliumWebFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = OracleOnSurface,
              )
              Text(
                text = "${remoteNodes.size} NODES",
                fontFamily = SplineSansMonoFamily,
                fontSize = 10.sp,
                color = OracleSecondary,
              )
            }
            Text(
              text =
                if (remoteNodes.isEmpty()) "No remote host linked yet. Open Stream Studio to launch Apollo, TigerVNC, or WebRTC."
                else "Active streams: ${remoteNodes.joinToString(", ") { it.title }}",
              fontFamily = PtSansCaptionFamily,
              fontSize = 12.sp,
              lineHeight = 16.sp,
              color = OracleOnSurfaceMuted,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        // Card 3: Sensor & Pose Telemetry
        Surface(
          shape = RoundedCornerShape(6.dp),
          color = OracleSurfaceCard,
          border = BorderStroke(1.dp, OracleOutlineVariant),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "Sensor & Horizon Telemetry",
                fontFamily = TitilliumWebFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = OracleOnSurface,
              )
              Text(
                text = dofMode,
                fontFamily = SplineSansMonoFamily,
                fontSize = 10.sp,
                color = OraclePrimary,
              )
            }
            Text(
              text =
                String.format(
                  Locale.US,
                  "YAW %+.1f°  •  PITCH %+.1f°  •  ROLL %+.1f°  •  ANCHOR %s",
                  pose.yawDeg,
                  pose.pitchDeg,
                  pose.rollDeg,
                  settings.anchorMode.label.uppercase(),
                ),
              fontFamily = SplineSansMonoFamily,
              fontSize = 11.sp,
              color = OracleOnSurfaceMuted,
            )
          }
        }
      }

      // Quick Directives 2x2 Grid
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Bottom,
        ) {
          Text(
            text = "Quick Directives",
            fontFamily = TitilliumWebFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            color = OracleOnSurface,
          )
          Text(
            text = "DEVICE & HUD",
            fontFamily = SplineSansMonoFamily,
            fontSize = 10.sp,
            color = OracleOutlineText,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          QuickDirectiveTile(
            title = if (settings.stealthModeEnabled) "Stealth: ON" else "Stealth Mode",
            subtitle = if (settings.stealthModeEnabled) "Dimmed HUD active" else "Dim chrome & mute grid",
            icon = Icons.Default.DoNotDisturbOn,
            accent = if (settings.stealthModeEnabled) OracleSecondary else OraclePrimary,
            highlighted = settings.stealthModeEnabled,
            enabled = !readOnly,
            testTag = "tile_stealth_mode",
            modifier = Modifier.weight(1f),
            onClick = onToggleStealth,
          )
          QuickDirectiveTile(
            title = "Detective Scan",
            subtitle = "Analyze image or query",
            icon = Icons.Default.DocumentScanner,
            accent = OracleSecondary,
            highlighted = false,
            enabled = !readOnly,
            testTag = "tile_detective_scan",
            modifier = Modifier.weight(1f),
            onClick = onOpenDetectiveScan,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          QuickDirectiveTile(
            title = "Stream Studio",
            subtitle = "Apollo, VNC & WebRTC",
            icon = Icons.Default.Router,
            accent = OraclePrimary,
            highlighted = false,
            enabled = !readOnly,
            testTag = "tile_stream_studio",
            modifier = Modifier.weight(1f),
            onClick = onOpenLauncher,
          )
          QuickDirectiveTile(
            title = "Voice HUD",
            subtitle = "Acoustic command link",
            icon = Icons.Default.GraphicEq,
            accent = OraclePrimary,
            highlighted = false,
            enabled = !readOnly,
            testTag = "tile_voice_hud",
            modifier = Modifier.weight(1f),
            onClick = onOpenVoiceHud,
          )
        }
      }

      // Quick Oracle Prompt Bar
      Surface(
        shape = RoundedCornerShape(4.dp),
        color = OracleSurfaceLowest,
        border = BorderStroke(1.dp, OracleOutlineVariant),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Default.Terminal,
            contentDescription = null,
            tint = OraclePrimary,
            modifier = Modifier.size(16.dp),
          )
          BasicTextField(
            value = promptInput,
            onValueChange = { if (!readOnly) promptInput = it },
            enabled = !readOnly,
            singleLine = true,
            textStyle =
              TextStyle(
                fontFamily = PtSansCaptionFamily,
                fontSize = 13.sp,
                color = OracleOnSurface,
              ),
            cursorBrush = SolidColor(OraclePrimaryContainer),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions =
              KeyboardActions(
                onSend = {
                  val q = promptInput.trim()
                  if (q.isNotEmpty()) {
                    promptInput = ""
                    onSubmitPrompt(q)
                  }
                }
              ),
            decorationBox = { inner ->
              Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                if (promptInput.isEmpty()) {
                  Text(
                    text = "Ask Oracle or issue directive…",
                    fontFamily = PtSansCaptionFamily,
                    fontSize = 13.sp,
                    color = OracleOutlineText,
                  )
                }
                inner()
              }
            },
            modifier = Modifier.weight(1f).testTag("input_briefing_prompt"),
          )
          if (promptInput.isNotBlank()) {
            IconButton(
              onClick = {
                val q = promptInput.trim()
                if (q.isNotEmpty()) {
                  promptInput = ""
                  onSubmitPrompt(q)
                }
              },
              enabled = !readOnly,
              modifier = Modifier.size(34.dp).testTag("btn_briefing_send_prompt"),
            ) {
              Icon(
                imageVector = Icons.Default.ArrowUpward,
                contentDescription = "Send prompt to Oracle",
                tint = OraclePrimaryContainer,
                modifier = Modifier.size(16.dp),
              )
            }
          } else {
            IconButton(
              onClick = onOpenVoiceHud,
              enabled = !readOnly,
              modifier = Modifier.size(34.dp).testTag("btn_briefing_mic"),
            ) {
              Icon(
                imageVector = Icons.Default.Mic,
                contentDescription = "Activate voice command",
                tint = OraclePrimary,
                modifier = Modifier.size(16.dp),
              )
            }
          }
        }
      }
    }

    // Sub-Navigation Dock
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .background(OracleSurfaceLowest)
          .border(BorderStroke(0.5.dp, OracleOutlineVariant))
          .padding(horizontal = 8.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      OracleBottomNavItem(
        label = "Briefing",
        icon = Icons.Default.Dashboard,
        selected = true,
        accent = OraclePrimary,
        enabled = !readOnly,
        testTag = "nav_briefing_active",
        modifier = Modifier.weight(1f),
        onClick = {},
      )
      OracleBottomNavItem(
        label = "Oracle Chat",
        icon = Icons.Default.Forum,
        selected = false,
        accent = OraclePrimary,
        enabled = !readOnly,
        testTag = "nav_briefing_to_chat",
        modifier = Modifier.weight(1f),
        onClick = onOpenDetectiveScan,
      )
      OracleBottomNavItem(
        label = "Voice HUD",
        icon = Icons.Default.GraphicEq,
        selected = false,
        accent = OracleSecondary,
        enabled = !readOnly,
        testTag = "nav_briefing_to_voice",
        modifier = Modifier.weight(1f),
        onClick = onOpenVoiceHud,
      )
    }
  }
}

@Composable
private fun QuickDirectiveTile(
  title: String,
  subtitle: String,
  icon: ImageVector,
  accent: Color,
  highlighted: Boolean,
  enabled: Boolean,
  testTag: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(6.dp),
    color = if (highlighted) OracleSurfaceCard else OracleSurfaceLow,
    border = BorderStroke(1.dp, if (highlighted) accent else OracleOutlineVariant),
    modifier =
      modifier
        .height(74.dp)
        .clip(RoundedCornerShape(6.dp))
        .clickable(enabled = enabled, onClick = onClick)
        .testTag(testTag),
  ) {
    Column(
      modifier = Modifier.fillMaxSize().padding(10.dp),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = title,
          fontFamily = TitilliumWebFamily,
          fontWeight = FontWeight.SemiBold,
          fontSize = 13.sp,
          color = OracleOnSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = accent,
          modifier = Modifier.size(16.dp),
        )
      }
      Text(
        text = subtitle,
        fontFamily = PtSansCaptionFamily,
        fontSize = 11.sp,
        color = OracleOnSurfaceMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
internal fun OracleBottomNavItem(
  label: String,
  icon: ImageVector,
  selected: Boolean,
  accent: Color,
  enabled: Boolean,
  testTag: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(4.dp),
    color = if (selected) OracleSurfaceHigh else Color.Transparent,
    border = if (selected) BorderStroke(1.dp, OracleOutlineVariant) else null,
    modifier =
      modifier
        .clip(RoundedCornerShape(4.dp))
        .clickable(enabled = enabled, onClick = onClick)
        .testTag(testTag),
  ) {
    Column(
      modifier = Modifier.padding(vertical = 5.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = if (selected) accent else OracleOnSurfaceMuted,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = label,
        fontFamily = SplineSansMonoFamily,
        fontSize = 10.sp,
        color = if (selected) accent else OracleOnSurfaceMuted,
        maxLines = 1,
      )
    }
  }
}

private fun readBatteryPercent(context: Context): Int {
  val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return -1
  val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
  return if (level in 0..100) level else -1
}
