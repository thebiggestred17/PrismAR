package com.example.ui.components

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ApolloAppEntry
import com.example.model.ApolloServerStatus
import com.example.model.ArtemisClientInfo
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

@Composable
internal fun ApolloArtemisWindowContent(
  window: SpatialWindow,
  status: ApolloServerStatus?,
  installedArtemis: ArtemisClientInfo?,
  compact: Boolean,
  readOnly: Boolean,
  onRefresh: () -> Unit,
  onPairPrismAr: (clientName: String) -> Unit,
  onStartStreamApp: (ApolloAppEntry) -> Unit,
  onSubmitPin: (pin: String, clientName: String) -> Unit,
  onOpenWebUi: () -> Unit,
  onLaunchArtemis: () -> Unit,
  onOpenTigerVnc: () -> Unit,
) {
  var pinCode by remember(window.id) { mutableStateOf("") }
  var clientName by remember(window.id) { mutableStateOf("PrismAR") }

  val statusColor =
    when {
      status == null || status.isChecking || status.isPairing -> HudAmber
      status.online -> HudPhosphorGreen
      else -> SignalCoral
    }

  val statusSummary =
    when {
      status == null || status.isChecking -> "Probing Apollo (${window.vncHost}:${window.apolloHttpPort})…"
      status.isPairing ->
        status.pairingPinPrompt?.let { "Pairing • Enter PIN $it in Apollo WebUI" }
          ?: "Pairing PrismAR with Apollo…"
      status.online -> {
        val pairTxt =
          when (status.pairStatus) {
            true -> "Paired"
            false -> "Not Paired"
            null -> "Reachable"
          }
        val streamTxt =
          if (status.currentGameId > 0) "Active #${status.currentGameId}"
          else status.stateText.ifBlank { "Idle" }
        "${status.hostname.ifBlank { window.vncHost }} • $pairTxt • $streamTxt"
      }
      else -> status.errorMessage ?: "Offline"
    }

  val appEntries =
    status?.appEntries?.takeIf { it.isNotEmpty() }
      ?: status?.appNames?.mapIndexed { idx, name -> ApolloAppEntry(id = idx + 1, title = name) }.orEmpty()

  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .background(ObsidianVoid.copy(alpha = 0.84f))
        .then(if (!readOnly) Modifier.verticalScroll(rememberScrollState()) else Modifier)
        .padding(if (compact) 8.dp else 10.dp),
    verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
  ) {
    // Apollo Host Telemetry Banner
    Surface(
      shape = RoundedCornerShape(10.dp),
      color = ElevatedGlassSurface.copy(alpha = 0.85f),
      border = BorderStroke(1.dp, statusColor.copy(alpha = 0.50f)),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier =
            Modifier
              .size(8.dp)
              .clip(CircleShape)
              .background(statusColor)
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Apollo ${window.vncHost} (Web :${window.apolloWebPort})",
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = statusSummary,
            style = MaterialTheme.typography.labelSmall,
            color = statusColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (!readOnly && !compact) {
          IconButton(
            onClick = onRefresh,
            modifier = Modifier.size(48.dp).testTag("apollo_refresh_${window.id}"),
          ) {
            Icon(
              imageVector = Icons.Default.Refresh,
              contentDescription = "Refresh Apollo host status",
              tint = OpticalCyan,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }

    // Pairing PIN Banner when actively pairing
    if (!status?.pairingPinPrompt.isNullOrBlank()) {
      Surface(
        shape = RoundedCornerShape(8.dp),
        color = HudAmber.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, HudAmber.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = "PrismAR Pairing PIN: ${status?.pairingPinPrompt}  (auto-sent if WebUI login set, or enter in WebUI :${window.apolloWebPort})",
          style = MaterialTheme.typography.labelSmall,
          color = HudAmber,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
      }
    }

    // Primary In-App Streaming & Pairing Row
    if (!compact && !readOnly) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        val defaultEntry = appEntries.firstOrNull() ?: ApolloAppEntry(id = 1, title = "Desktop")
        Button(
          onClick = { onStartStreamApp(defaultEntry) },
          enabled = status?.pairStatus == true,
          colors =
            ButtonDefaults.buttonColors(
              containerColor = OpticalTeal,
              contentColor = ObsidianVoid,
              disabledContainerColor = ElevatedGlassSurface,
              disabledContentColor = TextSecondary,
            ),
          shape = RoundedCornerShape(8.dp),
          contentPadding = PaddingValues(horizontal = 10.dp),
          modifier =
            Modifier
              .weight(1.35f)
              .heightIn(min = 48.dp)
              .testTag("apollo_stream_here_${window.id}"),
        ) {
          Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(
            text = if (status?.pairStatus == true) "Stream ${defaultEntry.title}" else "Pair to Stream",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        if (status?.pairStatus != true) {
          Button(
            onClick = { onPairPrismAr(clientName) },
            enabled = status?.isPairing != true,
            colors = ButtonDefaults.buttonColors(containerColor = OpticalCyan, contentColor = ObsidianVoid),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier =
              Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("apollo_pair_prismar_${window.id}"),
          ) {
            Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text(
              text = if (status?.isPairing == true) "Pairing…" else "Pair PrismAR",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
            )
          }
        }
      }
    }

    // Apps / Virtual Displays exposed by Apollo — tap any to stream in PrismAR!
    if (appEntries.isNotEmpty()) {
      Text(
        text = "TAP APP TO STREAM IN PRISMAR",
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
      )
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        appEntries.take(12).forEach { entry ->
          Surface(
            shape = RoundedCornerShape(8.dp),
            color = OpticalTeal.copy(alpha = 0.16f),
            border = BorderStroke(1.dp, OpticalTeal.copy(alpha = 0.55f)),
            modifier =
              Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = !readOnly && status?.pairStatus == true) {
                  onStartStreamApp(entry)
                }
                .testTag("apollo_app_chip_${entry.id}"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = OpticalTeal,
                modifier = Modifier.size(13.dp),
              )
              Text(
                text = entry.title,
                style = MaterialTheme.typography.labelSmall,
                color = OpticalTeal,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }
    }

    if (!compact && !readOnly) {
      // Secondary Actions: WebUI / TigerVNC / Optional External Artemis
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        OutlinedButton(
          onClick = onOpenWebUi,
          border = BorderStroke(1.dp, OpticalCyan.copy(alpha = 0.6f)),
          shape = RoundedCornerShape(8.dp),
          contentPadding = PaddingValues(horizontal = 8.dp),
          modifier =
            Modifier
              .weight(1f)
              .heightIn(min = 48.dp)
              .testTag("apollo_webui_${window.id}"),
        ) {
          Icon(Icons.Default.Language, contentDescription = null, tint = OpticalCyan, modifier = Modifier.size(14.dp))
          Spacer(Modifier.width(4.dp))
          Text("WebUI", style = MaterialTheme.typography.labelSmall, color = OpticalCyan, maxLines = 1)
        }
        OutlinedButton(
          onClick = onOpenTigerVnc,
          border = BorderStroke(1.dp, HudAmber.copy(alpha = 0.55f)),
          shape = RoundedCornerShape(8.dp),
          contentPadding = PaddingValues(horizontal = 8.dp),
          modifier =
            Modifier
              .weight(1f)
              .heightIn(min = 48.dp)
              .testTag("apollo_tigervnc_${window.id}"),
        ) {
          Icon(Icons.Default.Computer, contentDescription = null, tint = HudAmber, modifier = Modifier.size(14.dp))
          Spacer(Modifier.width(4.dp))
          Text("VNC", style = MaterialTheme.typography.labelSmall, color = HudAmber, maxLines = 1)
        }
        OutlinedButton(
          onClick = onLaunchArtemis,
          border = BorderStroke(1.dp, HairlineBorder),
          shape = RoundedCornerShape(8.dp),
          contentPadding = PaddingValues(horizontal = 8.dp),
          modifier =
            Modifier
              .weight(1f)
              .heightIn(min = 48.dp)
              .testTag("apollo_launch_artemis_${window.id}"),
        ) {
          Icon(Icons.Default.Gamepad, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(14.dp))
          Spacer(Modifier.width(4.dp))
          Text(
            text = if (installedArtemis != null) "Artemis" else "APK",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            maxLines = 1,
          )
        }
      }

      // Manual / External Artemis PIN Pairing Row (/api/pin)
      Surface(
        shape = RoundedCornerShape(8.dp),
        color = ElevatedGlassSurface.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Default.Lock,
              contentDescription = null,
              tint = OpticalCyan,
              modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
              text = "Submit PIN to Apollo (/api/pin)",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            CompactGlassInput(
              value = pinCode,
              onValueChange = { pinCode = it.filter { ch -> ch.isDigit() }.take(6) },
              placeholder = "PIN (4d)",
              numeric = true,
              modifier = Modifier.weight(1f).testTag("apollo_pin_input_${window.id}"),
            )
            CompactGlassInput(
              value = clientName,
              onValueChange = { clientName = it },
              placeholder = "Client",
              numeric = false,
              modifier = Modifier.weight(1.1f),
            )
            Button(
              onClick = { onSubmitPin(pinCode, clientName) },
              enabled = pinCode.length >= 4,
              colors = ButtonDefaults.buttonColors(containerColor = OpticalCyan, contentColor = ObsidianVoid),
              shape = RoundedCornerShape(8.dp),
              contentPadding = PaddingValues(horizontal = 10.dp),
              modifier = Modifier.heightIn(min = 48.dp).testTag("apollo_pin_submit_${window.id}"),
            ) {
              Text("Send", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
          }

          val pinMessage = status?.lastPinMessage
          if (!pinMessage.isNullOrBlank()) {
            Text(
              text = pinMessage,
              style = MaterialTheme.typography.labelSmall,
              color =
                if (pinMessage.contains("accepted", ignoreCase = true) ||
                  pinMessage.contains("Paired", ignoreCase = true)
                ) HudPhosphorGreen
                else HudAmber,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun CompactGlassInput(
  value: String,
  onValueChange: (String) -> Unit,
  placeholder: String,
  numeric: Boolean,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .height(40.dp)
        .clip(RoundedCornerShape(8.dp))
        .background(ObsidianVoid.copy(alpha = 0.85f))
        .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
        .padding(horizontal = 8.dp),
    contentAlignment = Alignment.CenterStart,
  ) {
    if (value.isEmpty()) {
      Text(
        text = placeholder,
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary.copy(alpha = 0.7f),
        maxLines = 1,
      )
    }
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      singleLine = true,
      keyboardOptions =
        if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number)
        else KeyboardOptions.Default,
      textStyle =
        MaterialTheme.typography.labelMedium.copy(
          color = TextPrimary,
          fontFamily = JetBrainsMonoFamily,
        ),
      cursorBrush = SolidColor(OpticalCyan),
      modifier = Modifier.fillMaxWidth(),
    )
  }
}
