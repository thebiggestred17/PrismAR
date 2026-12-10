package com.example.oracle

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.max

private const val TAG = "OracleAiRepository"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES =
  listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
  )

class OracleAiRepository {

  private val systemPrompt = content {
    text(
      "You are ORACLE, a concise tactical AR HUD and forensic engineering assistant embedded in PrismAR. " +
        "Deliver crisp, technical, actionable answers formatted cleanly for a compact spatial visor display."
    )
  }

  private val detectiveSchema =
    Schema.obj(
      properties =
        mapOf(
          "subjectTitle" to Schema.string(description = "Short technical identification title (2-5 words)"),
          "confidencePercent" to Schema.integer(description = "Estimated confidence integer from 0 to 100"),
          "summary" to Schema.string(description = "Concise 1-3 sentence forensic or visual analysis"),
          "specs" to
            Schema.array(
              items =
                Schema.obj(
                  properties =
                    mapOf(
                      "label" to Schema.string(description = "Short uppercase telemetry label (e.g. CLASS, INTERFACE)"),
                      "value" to Schema.string(description = "Concise technical readout value"),
                    )
                ),
              description = "2 to 4 concise key-value telemetry specifications",
            ),
          "followUpSuggestions" to
            Schema.array(
              items = Schema.string(),
              description = "2 to 3 short follow-up prompt chip labels (under 4 words each)",
            ),
          "actionLabel" to Schema.string(description = "Recommended tactical follow-up button label (2-3 words)"),
        ),
      optionalProperties = listOf("actionLabel"),
    )

  private fun createChatModel(modelName: String, level: ThinkingLevel): GenerativeModel =
    Firebase.ai.generativeModel(
      modelName = modelName,
      systemInstruction = systemPrompt,
      generationConfig =
        generationConfig {
          thinkingConfig = thinkingConfig { thinkingLevel = level }
        },
    )

  private fun createDetectiveModel(modelName: String, level: ThinkingLevel): GenerativeModel =
    Firebase.ai.generativeModel(
      modelName = modelName,
      systemInstruction = systemPrompt,
      generationConfig =
        generationConfig {
          responseMimeType = "application/json"
          responseSchema = detectiveSchema
          maxOutputTokens = 4096
          thinkingConfig = thinkingConfig { thinkingLevel = level }
        },
    )

  private val primaryChatModel by lazy {
    createChatModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
  }

  private val fallbackChatModel by lazy {
    createChatModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
  }

  private val primaryDetectiveModel by lazy {
    createDetectiveModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
  }

  private val fallbackDetectiveModel by lazy {
    createDetectiveModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
  }

  private fun isTransientAiFailure(e: Exception): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) return true
    if (e is ServerException) {
      val message = e.message.orEmpty().lowercase()
      if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
        return false
      }
      return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
        TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
    }
    return false
  }

  private suspend fun <T> runWithFallback(
    primary: GenerativeModel,
    fallback: GenerativeModel,
    block: suspend (GenerativeModel) -> T,
  ): T {
    try {
      return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!isTransientAiFailure(e)) throw e
      Log.w(TAG, "Primary model hit transient error; failing over", e)
    }
    return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
  }

  suspend fun streamChatTurn(
    history: List<Content>,
    prompt: String,
    workspaceContext: String,
    onDelta: (String) -> Unit,
  ): String {
    val enrichedPrompt =
      if (workspaceContext.isBlank()) prompt
      else "$prompt\n\n[Live PrismAR Telemetry: $workspaceContext]"
    return runWithFallback(primaryChatModel, fallbackChatModel) { model ->
      val chat = model.startChat(history = history)
      val accumulated = StringBuilder()
      chat.sendMessageStream(enrichedPrompt).collect { chunk ->
        val delta = chunk.text
        if (!delta.isNullOrEmpty()) {
          accumulated.append(delta)
          onDelta(accumulated.toString())
        }
      }
      accumulated.toString()
    }
  }

  suspend fun runDetectiveScan(
    bitmap: Bitmap,
    prompt: String,
    workspaceContext: String,
  ): DetectiveScanAnalysis {
    val userPrompt =
      prompt.ifBlank {
        "Perform a tactical forensic & technical scan of this image. Identify the object/hardware/document, key specs, and recommended next actions."
      }
    val payload = content {
      image(bitmap)
      text("$userPrompt\n\n[Live PrismAR Context: $workspaceContext]")
    }

    val jsonString =
      runWithFallback(primaryDetectiveModel, fallbackDetectiveModel) { model ->
        val buffer = StringBuilder()
        model.generateContentStream(payload).collect { chunk ->
          buffer.append(chunk.text.orEmpty())
        }
        buffer.toString()
      }

    if (jsonString.isBlank()) {
      throw IllegalStateException("Oracle returned an empty forensic analysis.")
    }

    return parseDetectiveJson(jsonString)
  }

  companion object {
    fun parseDetectiveJson(jsonString: String): DetectiveScanAnalysis {
      val root = JSONObject(jsonString)
      val title = root.optString("subjectTitle", "Optical Scan Subject").ifBlank { "Optical Scan Subject" }
      val confidence = root.optInt("confidencePercent", 92).coerceIn(0, 100)
      val summary = root.optString("summary", "Analysis completed.")
      val actionLabel = root.optString("actionLabel", "Deep Probe").ifBlank { "Deep Probe" }

      val specsArr = root.optJSONArray("specs")
      val specs = buildList {
        if (specsArr != null) {
          for (i in 0 until specsArr.length()) {
            val obj = specsArr.optJSONObject(i) ?: continue
            val lbl = obj.optString("label").trim()
            val value = obj.optString("value").trim()
            if (lbl.isNotEmpty() && value.isNotEmpty()) {
              add(DetectiveSpec(lbl.uppercase(), value))
            }
          }
        }
      }

      val chipsArr = root.optJSONArray("followUpSuggestions")
      val suggestions = buildList {
        if (chipsArr != null) {
          for (i in 0 until chipsArr.length()) {
            val s = chipsArr.optString(i).trim()
            if (s.isNotEmpty()) add(s)
          }
        }
      }

      return DetectiveScanAnalysis(
        subjectTitle = title,
        confidencePercent = confidence,
        summary = summary,
        specs = specs,
        followUpSuggestions = suggestions,
        actionLabel = actionLabel,
      )
    }

    /**
     * Parses spoken or typed voice HUD input into instant PrismAR spatial directives,
     * falling back to [ParsedVoiceCommand.AskOracle] for open-ended questions.
     */
    fun parseVoiceDirectives(rawInput: String): List<ParsedVoiceCommand> {
      val text = rawInput.trim()
      if (text.isEmpty()) return emptyList()
      val lower = text.lowercase()
      val results = mutableListOf<ParsedVoiceCommand>()

      if (lower.contains("stealth") || lower.contains("dim hud") || lower.contains("hide chrome")) {
        val disable = lower.contains("disable stealth") || lower.contains("exit stealth") || lower.contains("stealth off")
        results += ParsedVoiceCommand.ToggleStealth(enable = !disable)
      }
      if (lower.contains("recenter") || lower.contains("zero horizon") || lower.contains("reset orientation")) {
        results += ParsedVoiceCommand.RecenterHorizon
      }
      if (lower.contains("anchor") || lower.contains("bring windows") || lower.contains("pin all")) {
        results += ParsedVoiceCommand.AnchorAllHere
      }
      when {
        lower.contains("both") && (lower.contains("axis") || lower.contains("axes") || lower.contains("flip")) ->
          results += ParsedVoiceCommand.SetOpticalPreset("BOTH")
        lower.contains("x-axis") || lower.contains("x axis") || lower.contains("flip x") ->
          results += ParsedVoiceCommand.SetOpticalPreset("X")
        lower.contains("y-axis") || lower.contains("y axis") || lower.contains("flip y") ->
          results += ParsedVoiceCommand.SetOpticalPreset("Y")
        lower.contains("vr mode") || lower.contains("vr stereo") || lower.contains("stereo mode") ->
          results += ParsedVoiceCommand.SetOpticalPreset("VR")
        lower.contains("normal mode") || lower.contains("direct optics") || lower.contains("ar mode") ->
          results += ParsedVoiceCommand.SetOpticalPreset("NORMAL")
      }
      if (lower.contains("detective") || lower.contains("detective scan") || lower.startsWith("scan ")) {
        results += ParsedVoiceCommand.OpenDetectiveScan
      }
      if (lower.contains("briefing") || lower.contains("briefing hub")) {
        results += ParsedVoiceCommand.OpenBriefing
      }
      val wantsLauncher =
        lower.contains("stream studio") ||
          lower.contains("open launcher") ||
          lower.contains("open vnc") ||
          lower.contains("open apollo") ||
          lower.contains("open webrtc") ||
          lower.contains("launch vnc") ||
          lower.contains("launch apollo") ||
          lower.contains("launch webrtc")
      if (wantsLauncher) {
        results += ParsedVoiceCommand.OpenLauncher
      }
      if (lower.contains("show controls") || lower.contains("show chrome") || lower.contains("hide controls")) {
        results += ParsedVoiceCommand.ToggleChrome
      }

      if (results.isEmpty()) {
        results += ParsedVoiceCommand.AskOracle(text)
      }
      return results
    }

    /**
     * Loads and scales a Photo Picker image safely under 1280px max edge and < 4MB JPEG
     * so inline multimodal payloads never exceed the 20MB Gemini limit.
     */
    fun decodeScaledBitmap(context: Context, uri: Uri, maxDim: Int = 1280): Pair<Bitmap, String>? {
      return runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
          BitmapFactory.decodeStream(stream, null, opts)
        }
        val maxSide = max(opts.outWidth, opts.outHeight).coerceAtLeast(1)
        var sample = 1
        while (maxSide / sample > maxDim) {
          sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp =
          context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
          } ?: return null

        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, baos)
        val mb = baos.size() / (1024f * 1024f)
        val sizeStr = String.format(java.util.Locale.US, "%.1f MB", mb.coerceAtLeast(0.1f))
        bmp to sizeStr
      }.getOrNull()
    }
  }
}
