package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import com.example.oracle.VoiceDirectiveItem
import com.example.oracle.VoiceDirectiveStatus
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
import com.example.ui.theme.OracleSurfaceLowest
import com.example.ui.theme.PtSansCaptionFamily
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.SplineSansMonoFamily
import com.example.ui.theme.TitilliumWebFamily
import java.util.Locale
import kotlin.math.sin

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceCommandOverlay(
  transcript: String,
  directives: List<VoiceDirectiveItem>,
  onLiveTranscriptChange: (String) -> Unit,
  onExecuteCommand: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  BackHandler { onDismiss() }

  val context = LocalContext.current
  val currentExecute by rememberUpdatedState(onExecuteCommand)
  val currentLiveUpdate by rememberUpdatedState(onLiveTranscriptChange)

  var hasMicPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    )
  }
  val micPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasMicPermission = granted
    }

  val recognizerAvailable = remember(context) { SpeechRecognizer.isRecognitionAvailable(context) }
  var isMuted by remember { mutableStateOf(false) }
  var isListening by remember { mutableStateOf(false) }
  var showKeyboardMode by remember { mutableStateOf(!recognizerAvailable) }
  var keyboardText by remember { mutableStateOf("") }
  var rmsNormalized by remember { mutableFloatStateOf(0.15f) }
  var statusNote by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(Unit) {
    if (!hasMicPermission) {
      micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
  }

  val speechRecognizer = remember(context, recognizerAvailable) {
    if (recognizerAvailable) SpeechRecognizer.createSpeechRecognizer(context) else null
  }

  DisposableEffect(speechRecognizer) {
    val recognizer = speechRecognizer ?: return@DisposableEffect onDispose {}
    recognizer.setRecognitionListener(
      object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
          isListening = true
          statusNote = null
        }
        override fun onBeginningOfSpeech() {
          isListening = true
        }
        override fun onRmsChanged(rmsdB: Float) {
          rmsNormalized = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1.0f)
        }
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() {
          isListening = false
          rmsNormalized = 0.14f
        }
        override fun onError(error: Int) {
          isListening = false
          rmsNormalized = 0.10f
          statusNote =
            when (error) {
              SpeechRecognizer.ERROR_NO_MATCH,
              SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected — tap Unmute or use Keyboard"
              SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
              else -> "Speech link standby ($error) — tap Unmute or use Keyboard"
            }
        }
        override fun onResults(results: Bundle?) {
          isListening = false
          rmsNormalized = 0.15f
          val best =
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
          if (!best.isNullOrEmpty()) {
            currentLiveUpdate(best)
            currentExecute(best)
          }
        }
        override fun onPartialResults(partialResults: Bundle?) {
          val partial =
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
          if (!partial.isNullOrEmpty()) {
            currentLiveUpdate(partial)
          }
        }
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
      }
    )
    onDispose {
      runCatching { recognizer.cancel() }
      runCatching { recognizer.destroy() }
    }
  }

  LaunchedEffect(hasMicPermission, isMuted, showKeyboardMode, speechRecognizer) {
    val recognizer = speechRecognizer ?: return@LaunchedEffect
    if (hasMicPermission && !isMuted && !showKeyboardMode) {
      val intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
          putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
          putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
          putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        }
      runCatching { recognizer.startListening(intent) }
    } else {
      isListening = false
      runCatching { recognizer.stopListening() }
    }
  }

  val statusChipText =
    when {
      showKeyboardMode -> "KEYBOARD DIRECTIVE"
      !hasMicPermission -> "MIC PERMISSION NEEDED"
      !recognizerAvailable -> "SPEECH UNAVAILABLE"
      isMuted -> "MIC MUTED"
      isListening -> "LISTENING // 48 KHZ"
      else -> "SONAR STANDBY"
    }

  Box(
    modifier =
      Modifier
        .fillMaxSize()
        .zIndex(200f)
        .background(OracleSurfaceLowest.copy(alpha = 0.95f))
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .testTag("voice_command_overlay")
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .widthIn(max = 520.dp)
          .align(Alignment.Center)
          .padding(horizontal = 16.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      // Top Overlay Header
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .border(BorderStroke(0.dp, Color.Transparent))
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Box(
            modifier =
              Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (isListening) OraclePrimaryContainer else OracleSecondary)
          )
          Text(
            text = "VOICE HUD // ENCRYPTED",
            fontFamily = SplineSansMonoFamily,
            fontSize = 11.sp,
            letterSpacing = 0.8.sp,
            color = OraclePrimary,
          )
        }
        Surface(
          shape = RoundedCornerShape(4.dp),
          color = OracleSurfaceHigh,
          border = BorderStroke(1.dp, OracleOutlineVariant),
          modifier = Modifier.size(48.dp),
        ) {
          IconButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxSize().testTag("btn_close_voice_overlay"),
          ) {
            Icon(
              imageVector = Icons.Default.Close,
              contentDescription = "Close voice overlay",
              tint = OracleOnSurface,
            )
          }
        }
      }

      HorizontalDivider(color = OracleOutlineVariant, thickness = 1.dp)

      // Center Reticle + Live Transcript + Executing Directives
      Column(
        modifier =
          Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        AcousticSonarReticle(
          active = isListening && !isMuted,
          rmsLevel = rmsNormalized,
        )

        Surface(
          shape = RoundedCornerShape(4.dp),
          color = OracleSurfaceCard,
          border = BorderStroke(1.dp, OracleOutlineVariant),
        ) {
          Text(
            text = statusChipText,
            fontFamily = SplineSansMonoFamily,
            fontSize = 11.sp,
            letterSpacing = 0.8.sp,
            color = if (isListening) OraclePrimary else OracleSecondary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
          )
        }

        if (!hasMicPermission && !showKeyboardMode) {
          Button(
            onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            shape = RoundedCornerShape(4.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = OraclePrimaryContainer,
                contentColor = OracleOnPrimaryContainer,
              ),
            modifier = Modifier.height(48.dp).testTag("btn_grant_voice_mic"),
          ) {
            Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
              text = "Enable Microphone",
              fontFamily = TitilliumWebFamily,
              fontWeight = FontWeight.SemiBold,
            )
          }
        }

        Text(
          text =
            if (transcript.isNotBlank()) "\"$transcript\""
            else "Say or type a command like \"Engage Stealth Mode and Recenter Horizon\"",
          fontFamily = TitilliumWebFamily,
          fontWeight = FontWeight.SemiBold,
          fontSize = 21.sp,
          lineHeight = 27.sp,
          textAlign = TextAlign.Center,
          color = OracleOnSurface,
          modifier = Modifier.padding(horizontal = 8.dp),
        )

        if (statusNote != null) {
          Text(
            text = statusNote.orEmpty(),
            fontFamily = SplineSansMonoFamily,
            fontSize = 11.sp,
            color = OracleSecondary,
            textAlign = TextAlign.Center,
          )
        }

        if (showKeyboardMode) {
          Surface(
            shape = RoundedCornerShape(4.dp),
            color = OracleSurfaceCard,
            border = BorderStroke(1.dp, OraclePrimary),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              BasicTextField(
                value = keyboardText,
                onValueChange = { keyboardText = it },
                singleLine = true,
                textStyle =
                  TextStyle(
                    fontFamily = PtSansCaptionFamily,
                    fontSize = 14.sp,
                    color = OracleOnSurface,
                  ),
                cursorBrush = SolidColor(OraclePrimaryContainer),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions =
                  KeyboardActions(
                    onSend = {
                      val cmd = keyboardText.trim()
                      if (cmd.isNotEmpty()) {
                        keyboardText = ""
                        onExecuteCommand(cmd)
                      }
                    }
                  ),
                decorationBox = { inner ->
                  Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (keyboardText.isEmpty()) {
                      Text(
                        text = "Type directive or Oracle question...",
                        fontFamily = PtSansCaptionFamily,
                        fontSize = 13.sp,
                        color = OracleOutlineText,
                      )
                    }
                    inner()
                  }
                },
                modifier = Modifier.weight(1f).testTag("input_voice_keyboard_directive"),
              )
              IconButton(
                onClick = {
                  val cmd = keyboardText.trim()
                  if (cmd.isNotEmpty()) {
                    keyboardText = ""
                    onExecuteCommand(cmd)
                  }
                },
                modifier = Modifier.size(48.dp).testTag("btn_voice_keyboard_send"),
              ) {
                Icon(
                  imageVector = Icons.Default.ArrowUpward,
                  contentDescription = "Execute directive",
                  tint = OraclePrimaryContainer,
                )
              }
            }
          }
        }

        // Executing Directives Telemetry Card
        Surface(
          shape = RoundedCornerShape(6.dp),
          color = OracleSurfaceCard,
          border = BorderStroke(1.dp, OracleOutlineVariant),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Executing Directives",
                fontFamily = TitilliumWebFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = OraclePrimary,
              )
              Text(
                text =
                  if (directives.isEmpty()) "STANDBY"
                  else "${directives.size} / ${directives.size} READY",
                fontFamily = SplineSansMonoFamily,
                fontSize = 11.sp,
                color = OracleSecondary,
              )
            }

            if (directives.isEmpty()) {
              Text(
                text = "Tap a quick directive below or speak to trigger instant spatial actions:",
                fontFamily = PtSansCaptionFamily,
                fontSize = 12.sp,
                color = OracleOnSurfaceMuted,
              )
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                listOf(
                  "Engage Stealth Mode",
                  "Recenter Horizon",
                  "Anchor Windows Here",
                  "Open Detective Scan",
                  "Open Briefing Hub",
                ).forEach { sample ->
                  Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = OracleSurfaceHigh,
                    border = BorderStroke(1.dp, OracleOutlineVariant),
                    modifier =
                      Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { onExecuteCommand(sample) },
                  ) {
                    Text(
                      text = sample,
                      fontFamily = SplineSansMonoFamily,
                      fontSize = 11.sp,
                      color = OraclePrimary,
                      modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                  }
                }
              }
            } else {
              directives.forEachIndexed { idx, item ->
                Row(
                  modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    Icon(
                      imageVector =
                        if (item.status == VoiceDirectiveStatus.QUEUED) Icons.Default.Schedule
                        else Icons.Default.CheckCircle,
                      contentDescription = null,
                      tint =
                        if (item.status == VoiceDirectiveStatus.QUEUED) OracleSecondary
                        else OraclePrimary,
                      modifier = Modifier.size(16.dp),
                    )
                    Text(
                      text = item.label,
                      fontFamily = PtSansCaptionFamily,
                      fontSize = 13.sp,
                      color = OracleOnSurface,
                    )
                  }
                  Text(
                    text = item.statusText,
                    fontFamily = SplineSansMonoFamily,
                    fontSize = 11.sp,
                    color =
                      when (item.status) {
                        VoiceDirectiveStatus.ACTIVE -> OraclePrimary
                        VoiceDirectiveStatus.QUEUED -> OracleSecondary
                        VoiceDirectiveStatus.COMPLETE -> OracleOnSurfaceMuted
                      },
                  )
                }
                if (idx < directives.lastIndex) {
                  HorizontalDivider(color = OracleOutlineVariant, thickness = 0.5.dp)
                }
              }
            }
          }
        }
      }

      // Bottom Tactical Voice Controls
      HorizontalDivider(color = OracleOutlineVariant, thickness = 1.dp)
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(
          shape = RoundedCornerShape(4.dp),
          color = OracleSurfaceHigh,
          border = BorderStroke(1.dp, if (isMuted) SignalCoral else OracleOutlineVariant),
          modifier =
            Modifier
              .height(48.dp)
              .clip(RoundedCornerShape(4.dp))
              .clickable {
                showKeyboardMode = false
                isMuted = !isMuted
                if (!hasMicPermission && !isMuted) {
                  micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
              }
              .testTag("btn_voice_toggle_mute"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = if (isMuted) Icons.Default.Mic else Icons.Default.MicOff,
              contentDescription = null,
              tint = if (isMuted) SignalCoral else OraclePrimary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = if (isMuted) "Unmute" else "Mute Mic",
              fontFamily = TitilliumWebFamily,
              fontWeight = FontWeight.SemiBold,
              fontSize = 13.sp,
              color = if (isMuted) SignalCoral else OraclePrimary,
            )
          }
        }

        Button(
          onClick = onDismiss,
          shape = RoundedCornerShape(4.dp),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = OraclePrimaryContainer,
              contentColor = OracleOnPrimaryContainer,
            ),
          modifier = Modifier.height(48.dp).testTag("btn_voice_end"),
        ) {
          Icon(Icons.Default.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(
            text = "End Voice",
            fontFamily = TitilliumWebFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
          )
        }

        Surface(
          shape = RoundedCornerShape(4.dp),
          color = if (showKeyboardMode) OraclePrimaryContainer else OracleSurfaceHigh,
          border = BorderStroke(1.dp, if (showKeyboardMode) OraclePrimary else OracleOutlineVariant),
          modifier = Modifier.size(48.dp),
        ) {
          IconButton(
            onClick = { showKeyboardMode = !showKeyboardMode },
            modifier = Modifier.fillMaxSize().testTag("btn_voice_toggle_keyboard"),
          ) {
            Icon(
              imageVector = Icons.Default.Keyboard,
              contentDescription = "Switch to keyboard input",
              tint = if (showKeyboardMode) OracleOnPrimaryContainer else OracleOnSurface,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun AcousticSonarReticle(
  active: Boolean,
  rmsLevel: Float,
) {
  val transition = rememberInfiniteTransition(label = "sonar")
  val sweepDeg by transition.animateFloat(
    initialValue = 0f,
    targetValue = 360f,
    animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing)),
    label = "sweep",
  )
  val wavePhase by transition.animateFloat(
    initialValue = 0f,
    targetValue = 6.283185f,
    animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
    label = "wave",
  )

  Canvas(modifier = Modifier.size(184.dp)) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val center = Offset(cx, cy)
    val outerR = size.minDimension * 0.45f
    val midR = size.minDimension * 0.34f
    val innerR = size.minDimension * 0.23f

    // Outer dashed ring
    drawCircle(
      color = OracleOutlineVariant,
      radius = outerR,
      center = center,
      style =
        Stroke(
          width = 1.5.dp.toPx(),
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
        ),
    )

    // Middle cyan ring
    drawCircle(
      color = OraclePrimaryContainer.copy(alpha = if (active) 0.85f else 0.55f),
      radius = midR,
      center = center,
      style = Stroke(width = 1.5.dp.toPx()),
    )

    // Rotating sonar sweep arc
    rotate(degrees = sweepDeg, pivot = center) {
      drawArc(
        color = OraclePrimary.copy(alpha = if (active) 0.75f else 0.35f),
        startAngle = 0f,
        sweepAngle = 56f,
        useCenter = false,
        topLeft = Offset(cx - midR, cy - midR),
        size = Size(midR * 2f, midR * 2f),
        style = Stroke(width = 2.5.dp.toPx()),
      )
    }

    // Inner core backdrop + amber ring
    drawCircle(
      color = OracleSurface,
      radius = innerR,
      center = center,
    )
    drawCircle(
      color = OracleSecondary.copy(alpha = 0.65f),
      radius = innerR,
      center = center,
      style = Stroke(width = 1.dp.toPx()),
    )

    // 8 animated acoustic bars inside reticle
    val barCount = 8
    val barWidth = 4.dp.toPx()
    val gap = 6.dp.toPx()
    val totalWidth = barCount * barWidth + (barCount - 1) * gap
    val startX = cx - totalWidth / 2f
    val amplitude = if (active) (0.35f + rmsLevel * 0.65f) else 0.24f
    val envelope = listOf(0.26f, 0.55f, 0.84f, 1.0f, 0.78f, 0.48f, 0.34f, 0.20f)

    for (i in 0 until barCount) {
      val osc = 0.72f + 0.28f * sin(wavePhase + i * 0.85f)
      val barH = (76.dp.toPx() * envelope[i] * amplitude * osc).coerceAtLeast(8.dp.toPx())
      val x = startX + i * (barWidth + gap)
      val barColor =
        when (i) {
          2, 4 -> OraclePrimary
          6 -> OracleSecondary
          else -> OraclePrimaryContainer
        }
      drawRoundRect(
        color = barColor,
        topLeft = Offset(x, cy - barH / 2f),
        size = Size(barWidth, barH),
        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
      )
    }
  }
}
