package com.example.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.oracle.DetectiveScanAnalysis
import com.example.oracle.OracleAiRepository
import com.example.oracle.OracleChatMessage
import com.example.oracle.OracleMessageRole
import com.example.oracle.OracleUiState
import com.example.ui.theme.OracleOnPrimaryContainer
import com.example.ui.theme.OracleOnSecondaryContainer
import com.example.ui.theme.OracleOnSurface
import com.example.ui.theme.OracleOnSurfaceMuted
import com.example.ui.theme.OracleOutlineText
import com.example.ui.theme.OracleOutlineVariant
import com.example.ui.theme.OraclePrimary
import com.example.ui.theme.OraclePrimaryContainer
import com.example.ui.theme.OracleSecondary
import com.example.ui.theme.OracleSecondaryContainer
import com.example.ui.theme.OracleSurface
import com.example.ui.theme.OracleSurfaceCard
import com.example.ui.theme.OracleSurfaceHigh
import com.example.ui.theme.OracleSurfaceLowest
import com.example.ui.theme.PtSansCaptionFamily
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.SplineSansMonoFamily
import com.example.ui.theme.TitilliumWebFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun OracleScanWindowContent(
  messages: List<OracleChatMessage>,
  uiState: OracleUiState,
  readOnly: Boolean,
  onSendMessage: (prompt: String, bitmap: Bitmap?, label: String?, sizeLabel: String?) -> Unit,
  onLogCase: (DetectiveScanAnalysis) -> Unit,
  onClearSession: () -> Unit,
  onOpenBriefing: () -> Unit,
  onOpenVoiceHud: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val listState = rememberLazyListState()

  var composerText by remember { mutableStateOf("") }
  var pendingBitmap by remember { mutableStateOf<Bitmap?>(null) }
  var pendingLabel by remember { mutableStateOf<String?>(null) }
  var pendingSize by remember { mutableStateOf<String?>(null) }
  var pickerError by remember { mutableStateOf<String?>(null) }

  val photoPickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      if (uri != null) {
        pickerError = null
        scope.launch {
          val decoded = withContext(Dispatchers.IO) {
            OracleAiRepository.decodeScaledBitmap(context, uri)
          }
          if (decoded != null) {
            pendingBitmap = decoded.first
            pendingLabel = "SCAN_${System.currentTimeMillis() % 100}.JPG"
            pendingSize = decoded.second
          } else {
            pickerError = "Unable to decode the selected image."
          }
        }
      }
    }

  LaunchedEffect(messages.size, uiState) {
    if (messages.isNotEmpty()) {
      listState.animateScrollToItem(messages.lastIndex)
    }
  }

  val statusLabel =
    when (uiState) {
      OracleUiState.Loading -> "ANALYZING"
      is OracleUiState.Streaming -> "STREAMING"
      is OracleUiState.Error -> "LINK FAULT"
      OracleUiState.Success -> "FORENSIC ACTIVE"
      OracleUiState.Idle -> "SCAN READY"
    }

  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .background(OracleSurface)
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .background(OracleSurfaceLowest)
          .border(BorderStroke(0.5.dp, OracleOutlineVariant))
          .padding(horizontal = 12.dp, vertical = 8.dp),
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
              .background(
                if (uiState is OracleUiState.Error) SignalCoral
                else OraclePrimaryContainer
              )
        )
        Text(
          text = "Oracle // Detective Scan",
          fontFamily = TitilliumWebFamily,
          fontWeight = FontWeight.SemiBold,
          fontSize = 15.sp,
          color = OracleOnSurface,
        )
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = statusLabel,
          fontFamily = SplineSansMonoFamily,
          fontSize = 10.sp,
          color = if (uiState is OracleUiState.Error) SignalCoral else OracleSecondary,
        )
        if (messages.isNotEmpty() && !readOnly) {
          IconButton(
            onClick = onClearSession,
            modifier = Modifier.size(28.dp).testTag("btn_oracle_clear_session"),
          ) {
            Icon(
              imageVector = Icons.Default.DeleteSweep,
              contentDescription = "Clear Oracle thread",
              tint = OracleOutlineText,
              modifier = Modifier.size(15.dp),
            )
          }
        }
      }
    }

    LazyColumn(
      state = listState,
      modifier =
        Modifier
          .weight(1f)
          .fillMaxWidth()
          .padding(horizontal = 12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      item { Spacer(Modifier.height(2.dp)) }

      if (messages.isEmpty()) {
        item {
          ScanWelcomeCard(
            readOnly = readOnly,
            onPickPhoto = {
              photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
              )
            },
            onQuickPrompt = { prompt ->
              onSendMessage(prompt, null, null, null)
            },
          )
        }
      }

      items(messages, key = { it.id }) { msg ->
        if (msg.role == OracleMessageRole.USER) {
          ScanUserBubble(msg = msg)
        } else {
          ScanOracleBubble(
            msg = msg,
            readOnly = readOnly,
            onFollowUp = { prompt -> onSendMessage(prompt, null, null, null) },
            onNewScan = {
              photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
              )
            },
            onLogCase = onLogCase,
          )
        }
      }

      item { Spacer(Modifier.height(4.dp)) }
    }

    if (pickerError != null) {
      Text(
        text = pickerError.orEmpty(),
        fontFamily = SplineSansMonoFamily,
        fontSize = 10.sp,
        color = SignalCoral,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
      )
    }

    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .background(OracleSurfaceLowest)
          .border(BorderStroke(0.5.dp, OracleOutlineVariant))
    ) {
      if (pendingBitmap != null) {
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .padding(horizontal = 10.dp, vertical = 6.dp)
              .background(OracleSurfaceCard, RoundedCornerShape(4.dp))
              .border(1.dp, OracleSecondary, RoundedCornerShape(4.dp))
              .padding(6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Image(
            bitmap = pendingBitmap!!.asImageBitmap(),
            contentDescription = "Pending scan image",
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(3.dp)),
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = pendingLabel ?: "SCAN.JPG",
              fontFamily = SplineSansMonoFamily,
              fontSize = 10.sp,
              color = OracleSecondary,
            )
            Text(
              text = "${pendingSize ?: "READY"} • Tap send to scan",
              fontFamily = SplineSansMonoFamily,
              fontSize = 10.sp,
              color = OracleOnSurfaceMuted,
            )
          }
          IconButton(
            onClick = {
              pendingBitmap = null
              pendingLabel = null
              pendingSize = null
            },
            enabled = !readOnly,
            modifier = Modifier.size(28.dp),
          ) {
            Icon(
              Icons.Default.Close,
              contentDescription = "Remove image",
              tint = SignalCoral,
              modifier = Modifier.size(15.dp),
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Surface(
          shape = RoundedCornerShape(4.dp),
          color = OracleSurfaceHigh,
          border = BorderStroke(1.dp, OracleOutlineVariant),
          modifier =
            Modifier
              .size(40.dp)
              .clip(RoundedCornerShape(4.dp))
              .clickable(enabled = !readOnly) {
                photoPickerLauncher.launch(
                  PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
              }
              .testTag("btn_detective_pick_photo"),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.Default.PhotoCamera,
              contentDescription = "Pick image for Detective Scan",
              tint = OracleOnSurface,
              modifier = Modifier.size(18.dp),
            )
          }
        }

        Surface(
          shape = RoundedCornerShape(4.dp),
          color = OracleSurfaceCard,
          border = BorderStroke(1.dp, OracleOutlineVariant),
          modifier = Modifier.weight(1f).height(40.dp),
        ) {
          BasicTextField(
            value = composerText,
            onValueChange = { if (!readOnly) composerText = it },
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
                  val txt = composerText.trim()
                  if (txt.isNotEmpty() || pendingBitmap != null) {
                    val bmp = pendingBitmap
                    val lbl = pendingLabel
                    val sz = pendingSize
                    composerText = ""
                    pendingBitmap = null
                    pendingLabel = null
                    pendingSize = null
                    onSendMessage(txt, bmp, lbl, sz)
                  }
                }
              ),
            decorationBox = { inner ->
              Box(
                modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart,
              ) {
                if (composerText.isEmpty()) {
                  Text(
                    text = if (pendingBitmap != null) "Add scan instructions..." else "Ask follow-up or run command...",
                    fontFamily = PtSansCaptionFamily,
                    fontSize = 12.sp,
                    color = OracleOutlineText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                inner()
              }
            },
            modifier = Modifier.fillMaxSize().testTag("input_oracle_chat"),
          )
        }

        val canSend = !readOnly && (composerText.isNotBlank() || pendingBitmap != null) && uiState !is OracleUiState.Loading
        Surface(
          shape = RoundedCornerShape(4.dp),
          color = if (canSend) OraclePrimaryContainer else OracleSurfaceHigh,
          border = BorderStroke(1.dp, if (canSend) OraclePrimary else OracleOutlineVariant),
          modifier =
            Modifier
              .size(40.dp)
              .clip(RoundedCornerShape(4.dp))
              .clickable(enabled = canSend) {
                val txt = composerText.trim()
                val bmp = pendingBitmap
                val lbl = pendingLabel
                val sz = pendingSize
                composerText = ""
                pendingBitmap = null
                pendingLabel = null
                pendingSize = null
                onSendMessage(txt, bmp, lbl, sz)
              }
              .testTag("btn_oracle_send"),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.Default.ArrowUpward,
              contentDescription = "Send to Oracle",
              tint = if (canSend) OracleOnPrimaryContainer else OracleOutlineText,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }

      HorizontalDivider(color = OracleOutlineVariant, thickness = 0.5.dp)

      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        OracleBottomNavItem(
          label = "Briefing",
          icon = Icons.Default.Dashboard,
          selected = false,
          accent = OraclePrimary,
          enabled = !readOnly,
          testTag = "nav_chat_to_briefing",
          modifier = Modifier.weight(1f),
          onClick = onOpenBriefing,
        )
        OracleBottomNavItem(
          label = "Oracle Chat",
          icon = Icons.Default.Forum,
          selected = true,
          accent = OraclePrimary,
          enabled = !readOnly,
          testTag = "nav_chat_active",
          modifier = Modifier.weight(1f),
          onClick = {},
        )
        OracleBottomNavItem(
          label = "Voice HUD",
          icon = Icons.Default.GraphicEq,
          selected = false,
          accent = OracleSecondary,
          enabled = !readOnly,
          testTag = "nav_chat_to_voice",
          modifier = Modifier.weight(1f),
          onClick = onOpenVoiceHud,
        )
      }
    }
  }
}

@Composable
private fun ScanWelcomeCard(
  readOnly: Boolean,
  onPickPhoto: () -> Unit,
  onQuickPrompt: (String) -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(6.dp),
    color = OracleSurfaceCard,
    border = BorderStroke(1.dp, OracleOutlineVariant),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Default.DocumentScanner,
          contentDescription = null,
          tint = OracleSecondary,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = "DETECTIVE SCAN & ORACLE LINK",
          fontFamily = SplineSansMonoFamily,
          fontSize = 11.sp,
          color = OraclePrimary,
        )
      }
      Text(
        text = "Attach a hardware photo, schematic, or document for structured forensic telemetry, or ask Oracle about your live AR workspace.",
        fontFamily = PtSansCaptionFamily,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = OracleOnSurfaceMuted,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = onPickPhoto,
          enabled = !readOnly,
          shape = RoundedCornerShape(4.dp),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = OracleSecondaryContainer,
              contentColor = OracleOnSecondaryContainer,
            ),
          modifier = Modifier.height(36.dp).testTag("btn_onboarding_scan_photo"),
        ) {
          Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(14.dp))
          Spacer(Modifier.width(5.dp))
          Text(
            text = "Scan Image",
            fontFamily = TitilliumWebFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
          )
        }
        Surface(
          shape = RoundedCornerShape(4.dp),
          color = OracleSurfaceHigh,
          border = BorderStroke(1.dp, OracleOutlineVariant),
          modifier =
            Modifier
              .height(36.dp)
              .clip(RoundedCornerShape(4.dp))
              .clickable(enabled = !readOnly) {
                onQuickPrompt("Summarize my active PrismAR spatial telemetry and suggest optimal HUD optics.")
              }
              .testTag("btn_onboarding_analyze_hud"),
        ) {
          Box(modifier = Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            Text(
              text = "Analyze HUD",
              fontFamily = SplineSansMonoFamily,
              fontSize = 11.sp,
              color = OraclePrimary,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ScanUserBubble(msg: OracleChatMessage) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.End,
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Surface(
      shape = RoundedCornerShape(6.dp),
      color = OracleSurfaceHigh,
      border = BorderStroke(1.dp, OracleOutlineVariant),
      modifier = Modifier.widthIn(max = 260.dp),
    ) {
      Column(
        modifier = Modifier.padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (msg.imageBitmap != null) {
          Column(
            modifier =
              Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .border(1.dp, OracleSecondary, RoundedCornerShape(4.dp))
          ) {
            Image(
              bitmap = msg.imageBitmap.asImageBitmap(),
              contentDescription = msg.imageLabel ?: "Attached scan image",
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxWidth().height(98.dp),
            )
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .background(OracleSurfaceLowest)
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = msg.imageLabel ?: "SCAN.JPG",
                fontFamily = SplineSansMonoFamily,
                fontSize = 10.sp,
                color = OracleSecondary,
              )
              Text(
                text = msg.imageSizeLabel ?: "",
                fontFamily = SplineSansMonoFamily,
                fontSize = 10.sp,
                color = OracleOnSurfaceMuted,
              )
            }
          }
        }
        Text(
          text = msg.text,
          fontFamily = PtSansCaptionFamily,
          fontSize = 12.sp,
          lineHeight = 17.sp,
          color = OracleOnSurface,
        )
      }
    }
    Text(
      text = "${msg.timestampText} // SENT",
      fontFamily = SplineSansMonoFamily,
      fontSize = 10.sp,
      color = OracleOutlineText,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScanOracleBubble(
  msg: OracleChatMessage,
  readOnly: Boolean,
  onFollowUp: (String) -> Unit,
  onNewScan: () -> Unit,
  onLogCase: (DetectiveScanAnalysis) -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.Start,
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(
        imageVector = Icons.Default.Psychology,
        contentDescription = null,
        tint = OraclePrimary,
        modifier = Modifier.size(14.dp),
      )
      Text(
        text = if (msg.isStreaming) "ORACLE ANALYSIS // STREAMING" else "ORACLE ANALYSIS",
        fontFamily = SplineSansMonoFamily,
        fontSize = 10.sp,
        letterSpacing = 0.6.sp,
        color = OraclePrimary,
      )
      if (msg.isStreaming) {
        CircularProgressIndicator(
          modifier = Modifier.size(10.dp),
          strokeWidth = 1.5.dp,
          color = OraclePrimaryContainer,
        )
      }
    }

    if (msg.errorMessage != null) {
      Surface(
        shape = RoundedCornerShape(6.dp),
        color = OracleSurfaceCard,
        border = BorderStroke(1.dp, SignalCoral.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(10.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            Icons.Default.WarningAmber,
            contentDescription = null,
            tint = SignalCoral,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = msg.errorMessage,
            fontFamily = PtSansCaptionFamily,
            fontSize = 12.sp,
            color = SignalCoral,
          )
        }
      }
    } else if (msg.analysis != null) {
      val analysis = msg.analysis
      Surface(
        shape = RoundedCornerShape(6.dp),
        color = OracleSurfaceCard,
        border = BorderStroke(1.dp, OracleOutlineVariant),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(10.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = analysis.subjectTitle,
              fontFamily = TitilliumWebFamily,
              fontWeight = FontWeight.SemiBold,
              fontSize = 15.sp,
              color = OracleOnSurface,
              modifier = Modifier.weight(1f),
            )
            Text(
              text = "${analysis.confidencePercent}% MATCH",
              fontFamily = SplineSansMonoFamily,
              fontSize = 10.sp,
              color = OracleSecondary,
            )
          }

          Text(
            text = analysis.summary,
            fontFamily = PtSansCaptionFamily,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = OracleOnSurfaceMuted,
          )

          if (analysis.specs.isNotEmpty()) {
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .background(OracleSurfaceLowest, RoundedCornerShape(4.dp))
                  .border(1.dp, OracleOutlineVariant, RoundedCornerShape(4.dp))
                  .padding(8.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              analysis.specs.chunked(2).forEach { pair ->
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  pair.forEach { spec ->
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = spec.label,
                        fontFamily = SplineSansMonoFamily,
                        fontSize = 10.sp,
                        color = OracleOutlineText,
                      )
                      Text(
                        text = spec.value,
                        fontFamily = SplineSansMonoFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = OracleOnSurface,
                      )
                    }
                  }
                  if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                  }
                }
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Button(
              onClick = {
                onFollowUp("Provide deep technical diagnostics and verification checks for ${analysis.subjectTitle}.")
              },
              enabled = !readOnly,
              shape = RoundedCornerShape(4.dp),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = OracleSecondaryContainer,
                  contentColor = OracleOnSecondaryContainer,
                ),
              modifier = Modifier.height(34.dp).testTag("btn_analysis_deep_probe"),
            ) {
              Text(
                text = analysis.actionLabel,
                fontFamily = TitilliumWebFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
              )
            }

            Surface(
              shape = RoundedCornerShape(4.dp),
              color = OracleSurfaceHigh,
              border = BorderStroke(1.dp, OracleOutlineVariant),
              modifier =
                Modifier
                  .height(34.dp)
                  .clip(RoundedCornerShape(4.dp))
                  .clickable(enabled = !readOnly) { onLogCase(analysis) }
                  .testTag("btn_analysis_log_case"),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Icon(
                  Icons.Default.NoteAdd,
                  contentDescription = null,
                  tint = OraclePrimary,
                  modifier = Modifier.size(14.dp),
                )
                Text(
                  text = "Log Case",
                  fontFamily = TitilliumWebFamily,
                  fontWeight = FontWeight.SemiBold,
                  fontSize = 12.sp,
                  color = OraclePrimary,
                )
              }
            }
          }
        }
      }

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        analysis.followUpSuggestions.forEach { chip ->
          Surface(
            shape = RoundedCornerShape(4.dp),
            color = OracleSurfaceHigh,
            border = BorderStroke(1.dp, OracleOutlineVariant),
            modifier =
              Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(enabled = !readOnly) { onFollowUp(chip) },
          ) {
            Text(
              text = chip,
              fontFamily = SplineSansMonoFamily,
              fontSize = 10.sp,
              color = OraclePrimary,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            )
          }
        }
        Surface(
          shape = RoundedCornerShape(4.dp),
          color = OracleSurfaceHigh,
          border = BorderStroke(1.dp, OracleOutlineVariant),
          modifier =
            Modifier
              .clip(RoundedCornerShape(4.dp))
              .clickable(enabled = !readOnly, onClick = onNewScan),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              Icons.Default.DocumentScanner,
              contentDescription = null,
              tint = OracleSecondary,
              modifier = Modifier.size(12.dp),
            )
            Text(
              text = "New Scan",
              fontFamily = SplineSansMonoFamily,
              fontSize = 10.sp,
              color = OracleSecondary,
            )
          }
        }
      }
    } else {
      Surface(
        shape = RoundedCornerShape(6.dp),
        color = OracleSurfaceCard,
        border = BorderStroke(1.dp, OracleOutlineVariant),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = msg.text.ifBlank { "Establishing encrypted Oracle link..." },
          fontFamily = PtSansCaptionFamily,
          fontSize = 12.sp,
          lineHeight = 17.sp,
          color = if (msg.text.isBlank()) OracleOutlineText else OracleOnSurface,
          modifier = Modifier.padding(10.dp),
        )
      }
    }
  }
}
