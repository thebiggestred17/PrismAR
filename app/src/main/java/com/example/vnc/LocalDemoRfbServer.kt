package com.example.vnc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Genuine RFC 6143 RFB 3.8 TCP VNC server running locally on 127.0.0.1.
 * Renders an interactive spatial desktop workstation with clickable tabs, terminal input,
 * and live system telemetry so VNC-in-browser can be used immediately even without an external LAN PC.
 */
class LocalDemoRfbServer {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var serverSocket: ServerSocket? = null
  private var acceptJob: Job? = null

  @Volatile
  var port: Int = 0
    private set

  private val width = 640
  private val height = 400

  fun start(): Int {
    if (serverSocket != null && port > 0) return port
    val ss = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    serverSocket = ss
    port = ss.localPort
    acceptJob =
      scope.launch {
        while (isActive && !ss.isClosed) {
          val client = runCatching { ss.accept() }.getOrNull() ?: break
          launch { serveSession(client) }
        }
      }
    return port
  }

  fun stop() {
    acceptJob?.cancel()
    runCatching { serverSocket?.close() }
    serverSocket = null
    port = 0
    scope.cancel()
  }

  private fun serveSession(socket: Socket) {
    val bitmap by lazy(LazyThreadSafetyMode.NONE) {
      Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }
    val canvas by lazy(LazyThreadSafetyMode.NONE) { Canvas(bitmap) }
    val intPixels by lazy(LazyThreadSafetyMode.NONE) { IntArray(width * height) }
    val rawBytes by lazy(LazyThreadSafetyMode.NONE) { ByteArray(width * height * 4) }

    var cursorX = width / 2f
    var cursorY = height / 2f
    var activeTab = 0 // 0 = Terminal, 1 = Telemetry
    val terminalLines =
      mutableListOf(
        "PrismOS Spatial Workstation [RFB 3.8]",
        "Connected via Browser HTML5 Canvas + WebSocket",
        "Click tabs or type keys to interact live.",
        "> status --optics",
        "  X/Y Reflection: READY | Stereo SBS: READY",
      )
    var currentInput = "> "
    var clickPulse = 0

    try {
      socket.tcpNoDelay = true
      val input = BufferedInputStream(socket.getInputStream())
      val output = socket.getOutputStream()

      // 1. ProtocolVersion
      output.write("RFB 003.008\n".toByteArray(Charsets.US_ASCII))
      output.flush()
      readExact(input, 12) ?: return

      // 2. Security: 1 type -> None (1)
      output.write(byteArrayOf(1, 1))
      output.flush()
      val chosenSec = readExact(input, 1) ?: return
      if (chosenSec[0].toInt() != 1) return

      // 3. SecurityResult OK (0)
      output.write(byteArrayOf(0, 0, 0, 0))
      output.flush()

      // 4. ClientInit
      readExact(input, 1) ?: return

      // 5. ServerInit
      val nameBytes = "PrismAR Local Workstation".toByteArray(Charsets.UTF_8)
      val initBuf = ByteBuffer.allocate(24 + nameBytes.size)
      initBuf.putShort(width.toShort())
      initBuf.putShort(height.toShort())
      // PixelFormat: 32bpp, depth 24, little-endian, true-color
      initBuf.put(32)
      initBuf.put(24)
      initBuf.put(0)
      initBuf.put(1)
      initBuf.putShort(255)
      initBuf.putShort(255)
      initBuf.putShort(255)
      initBuf.put(0)
      initBuf.put(8)
      initBuf.put(16)
      initBuf.put(byteArrayOf(0, 0, 0))
      initBuf.putInt(nameBytes.size)
      initBuf.put(nameBytes)
      output.write(initBuf.array())
      output.flush()

      var frameTick = 0
      var lastBtn = 0

      while (!socket.isClosed) {
        val msgType = input.read()
        if (msgType == -1) break
        when (msgType) {
          0 -> readExact(input, 19) ?: break // SetPixelFormat
          2 -> { // SetEncodings
            val hdr = readExact(input, 3) ?: break
            val count = ((hdr[1].toInt() and 0xFF) shl 8) or (hdr[2].toInt() and 0xFF)
            if (count > 0) readExact(input, count * 4) ?: break
          }
          3 -> { // FramebufferUpdateRequest
            readExact(input, 9) ?: break
            frameTick++
            if (clickPulse > 0) clickPulse--
            renderDesktop(
              canvas = canvas,
              cursorX = cursorX,
              cursorY = cursorY,
              activeTab = activeTab,
              terminalLines = terminalLines,
              currentInput = currentInput,
              tick = frameTick,
              clickPulse = clickPulse,
            )
            sendFullRawFrame(output, bitmap, intPixels, rawBytes)
          }
          4 -> { // KeyEvent
            val ev = readExact(input, 7) ?: break
            val down = ev[0].toInt() != 0
            val keysym =
              ((ev[3].toInt() and 0xFF) shl 24) or
                ((ev[4].toInt() and 0xFF) shl 16) or
                ((ev[5].toInt() and 0xFF) shl 8) or
                (ev[6].toInt() and 0xFF)
            if (down) {
              when (keysym) {
                0xFF0D -> { // Enter
                  terminalLines.add(currentInput)
                  if (currentInput.trim() == "> clear") {
                    terminalLines.clear()
                  } else if (currentInput.trim() == "> help") {
                    terminalLines.add("Commands: help, clear, status, mode")
                  } else if (currentInput.length > 2) {
                    terminalLines.add("ok: executed '${currentInput.drop(2)}'")
                  }
                  while (terminalLines.size > 11) terminalLines.removeAt(0)
                  currentInput = "> "
                }
                0xFF08 -> { // Backspace
                  if (currentInput.length > 2) currentInput = currentInput.dropLast(1)
                }
                in 32..126 -> {
                  if (currentInput.length < 48) currentInput += keysym.toChar()
                }
              }
            }
          }
          5 -> { // PointerEvent
            val ev = readExact(input, 5) ?: break
            val mask = ev[0].toInt() and 0xFF
            cursorX = (((ev[1].toInt() and 0xFF) shl 8) or (ev[2].toInt() and 0xFF)).toFloat()
            cursorY = (((ev[3].toInt() and 0xFF) shl 8) or (ev[4].toInt() and 0xFF)).toFloat()
            if (mask != 0 && lastBtn == 0) {
              clickPulse = 6
              // Check top tab clicks
              if (cursorY in 44f..76f) {
                if (cursorX in 24f..160f) activeTab = 0
                else if (cursorX in 168f..304f) activeTab = 1
              } else if (cursorY in 44f..76f && cursorX in 500f..616f) {
                terminalLines.add("> ping 127.0.0.1 -> 0.4ms OK")
                while (terminalLines.size > 11) terminalLines.removeAt(0)
              }
            }
            lastBtn = mask
          }
          6 -> { // ClientCutText
            val hdr = readExact(input, 7) ?: break
            val len =
              ((hdr[3].toInt() and 0xFF) shl 24) or
                ((hdr[4].toInt() and 0xFF) shl 16) or
                ((hdr[5].toInt() and 0xFF) shl 8) or
                (hdr[6].toInt() and 0xFF)
            if (len > 0 && len < 65536) readExact(input, len)
          }
        }
      }
    } catch (_: Throwable) {
    } finally {
      bitmap.recycle()
      runCatching { socket.close() }
    }
  }

  private fun renderDesktop(
    canvas: Canvas,
    cursorX: Float,
    cursorY: Float,
    activeTab: Int,
    terminalLines: List<String>,
    currentInput: String,
    tick: Int,
    clickPulse: Int,
  ) {
    // Deep obsidian desktop background
    canvas.drawColor(Color.rgb(6, 11, 20))

    val gridPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(30, 56, 189, 248)
        strokeWidth = 1f
      }
    for (x in 0..width step 32) canvas.drawLine(x.toFloat(), 0f, x.toFloat(), height.toFloat(), gridPaint)
    for (y in 0..height step 32) canvas.drawLine(0f, y.toFloat(), width.toFloat(), y.toFloat(), gridPaint)

    // Top bar
    val barPaint = Paint().apply { color = Color.rgb(12, 20, 36) }
    canvas.drawRect(0f, 0f, width.toFloat(), 34f, barPaint)
    val accentLine = Paint().apply { color = Color.rgb(56, 189, 248); strokeWidth = 2f }
    canvas.drawLine(0f, 34f, width.toFloat(), 34f, accentLine)

    val titlePaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(56, 189, 248)
        textSize = 14f
        typeface = Typeface.MONOSPACE
        isFakeBoldText = true
      }
    canvas.drawText("PRISM-OS // RFB 3.8 VNC", 16f, 22f, titlePaint)

    val timeStr = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
    val timePaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(45, 212, 191)
        textSize = 13f
        typeface = Typeface.MONOSPACE
      }
    canvas.drawText(timeStr, 548f, 22f, timePaint)

    // Tabs
    fun drawTab(left: Float, right: Float, text: String, selected: Boolean) {
      val rect = RectF(left, 44f, right, 74f)
      val fill =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
          color = if (selected) Color.rgb(18, 49, 72) else Color.rgb(15, 23, 42)
        }
      val stroke =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.STROKE
          strokeWidth = 1.5f
          color = if (selected) Color.rgb(56, 189, 248) else Color.rgb(51, 65, 85)
        }
      canvas.drawRoundRect(rect, 8f, 8f, fill)
      canvas.drawRoundRect(rect, 8f, 8f, stroke)
      val tp =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
          color = if (selected) Color.WHITE else Color.rgb(148, 163, 184)
          textSize = 12f
          typeface = Typeface.MONOSPACE
        }
      canvas.drawText(text, left + 14f, 63f, tp)
    }
    drawTab(24f, 160f, "[1] TERMINAL", activeTab == 0)
    drawTab(168f, 304f, "[2] TELEMETRY", activeTab == 1)
    drawTab(500f, 616f, "PING HOST", false)

    // Main panel
    val panelRect = RectF(24f, 86f, 616f, 376f)
    val panelFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 11, 17, 30) }
    val panelStroke =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.argb(120, 56, 189, 248)
      }
    canvas.drawRoundRect(panelRect, 12f, 12f, panelFill)
    canvas.drawRoundRect(panelRect, 12f, 12f, panelStroke)

    val bodyPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(226, 232, 240)
        textSize = 13f
        typeface = Typeface.MONOSPACE
      }

    if (activeTab == 0) {
      var y = 114f
      terminalLines.forEach { line ->
        bodyPaint.color =
          if (line.startsWith(">")) Color.rgb(45, 212, 191) else Color.rgb(203, 213, 225)
        canvas.drawText(line, 40f, y, bodyPaint)
        y += 21f
      }
      bodyPaint.color = Color.rgb(56, 189, 248)
      val cursorBlink = if ((tick / 4) % 2 == 0) "_" else " "
      canvas.drawText(currentInput + cursorBlink, 40f, y + 4f, bodyPaint)
    } else {
      val amber = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(251, 191, 36)
        textSize = 14f
        typeface = Typeface.MONOSPACE
      }
      canvas.drawText("OPTICAL LINK TELEMETRY", 44f, 118f, amber)
      val barBg = Paint().apply { color = Color.rgb(30, 41, 59) }
      val barFg = Paint().apply { color = Color.rgb(45, 212, 191) }
      val labels = listOf("RFB STREAM", "BROWSER WS", "HUD RENDER", "FRAME SYNC")
      labels.forEachIndexed { idx, lbl ->
        val top = 145f + idx * 52f
        canvas.drawText(lbl, 44f, top, bodyPaint)
        canvas.drawRoundRect(RectF(170f, top - 14f, 560f, top + 4f), 6f, 6f, barBg)
        val pct = 0.55f + 0.35f * kotlin.math.sin((tick * 0.3 + idx).toDouble()).toFloat()
        canvas.drawRoundRect(RectF(170f, top - 14f, 170f + 390f * pct, top + 4f), 6f, 6f, barFg)
      }
    }

    // Cursor + click pulse
    if (clickPulse > 0) {
      val pulsePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.STROKE
          strokeWidth = 2f
          color = Color.argb((clickPulse * 40).coerceAtMost(255), 45, 212, 191)
        }
      canvas.drawCircle(cursorX, cursorY, (7 - clickPulse) * 4f, pulsePaint)
    }
    val crossPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(251, 191, 36)
        strokeWidth = 2f
      }
    canvas.drawLine(cursorX - 8f, cursorY, cursorX + 8f, cursorY, crossPaint)
    canvas.drawLine(cursorX, cursorY - 8f, cursorX, cursorY + 8f, crossPaint)
  }

  private fun sendFullRawFrame(
    output: OutputStream,
    bitmap: Bitmap,
    intPixels: IntArray,
    rawBytes: ByteArray,
  ) {
    bitmap.getPixels(intPixels, 0, width, 0, 0, width, height)
    var outIdx = 0
    for (p in intPixels) {
      rawBytes[outIdx++] = ((p ushr 16) and 0xFF).toByte() // R
      rawBytes[outIdx++] = ((p ushr 8) and 0xFF).toByte()  // G
      rawBytes[outIdx++] = (p and 0xFF).toByte()           // B
      rawBytes[outIdx++] = 0xFF.toByte()
    }
    val header = ByteBuffer.allocate(16)
    header.put(0) // FramebufferUpdate
    header.put(0)
    header.putShort(1) // 1 rectangle
    header.putShort(0)
    header.putShort(0)
    header.putShort(width.toShort())
    header.putShort(height.toShort())
    header.putInt(0) // Raw encoding
    output.write(header.array())
    output.write(rawBytes)
    output.flush()
  }

  private fun readExact(input: InputStream, count: Int): ByteArray? {
    val buf = ByteArray(count)
    var off = 0
    while (off < count) {
      val r = input.read(buf, off, count - off)
      if (r <= 0) return null
      off += r
    }
    return buf
  }
}
