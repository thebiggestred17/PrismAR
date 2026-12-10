package com.example.oracle

import android.graphics.Bitmap

enum class OracleMessageRole {
  USER,
  ORACLE,
}

data class DetectiveSpec(
  val label: String,
  val value: String,
)

data class DetectiveScanAnalysis(
  val subjectTitle: String,
  val confidencePercent: Int,
  val summary: String,
  val specs: List<DetectiveSpec>,
  val followUpSuggestions: List<String>,
  val actionLabel: String = "Deep Probe",
)

data class OracleChatMessage(
  val id: String,
  val role: OracleMessageRole,
  val timestampText: String,
  val text: String,
  val imageBitmap: Bitmap? = null,
  val imageLabel: String? = null,
  val imageSizeLabel: String? = null,
  val analysis: DetectiveScanAnalysis? = null,
  val isStreaming: Boolean = false,
  val errorMessage: String? = null,
)

sealed interface OracleUiState {
  data object Idle : OracleUiState
  data object Loading : OracleUiState
  data class Streaming(val text: String) : OracleUiState
  data object Success : OracleUiState
  data class Error(val message: String) : OracleUiState
}

enum class VoiceDirectiveStatus {
  ACTIVE,
  QUEUED,
  COMPLETE,
}

data class VoiceDirectiveItem(
  val id: String,
  val label: String,
  val statusText: String,
  val status: VoiceDirectiveStatus,
)

sealed interface ParsedVoiceCommand {
  data class ToggleStealth(val enable: Boolean) : ParsedVoiceCommand
  data object RecenterHorizon : ParsedVoiceCommand
  data object AnchorAllHere : ParsedVoiceCommand
  data class SetOpticalPreset(val preset: String) : ParsedVoiceCommand
  data object OpenBriefing : ParsedVoiceCommand
  data object OpenDetectiveScan : ParsedVoiceCommand
  data object OpenLauncher : ParsedVoiceCommand
  data object ToggleChrome : ParsedVoiceCommand
  data class AskOracle(val query: String) : ParsedVoiceCommand
}
