package com.mine.mio.core.browser.cdp

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Base64
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class CdpKeySpec(
    val key: String,
    val code: String,
    val vk: Int,
    val text: String? = null,
)

internal object CdpInputDispatcher {

    fun resolveKey(rawKey: String): CdpKeySpec? = when (rawKey.trim().lowercase()) {
        "enter", "return" -> CdpKeySpec("Enter", "Enter", 13, "\r")
        "tab" -> CdpKeySpec("Tab", "Tab", 9)
        "escape", "esc" -> CdpKeySpec("Escape", "Escape", 27)
        "backspace" -> CdpKeySpec("Backspace", "Backspace", 8)
        "delete", "del" -> CdpKeySpec("Delete", "Delete", 46)
        "space", " " -> CdpKeySpec(" ", "Space", 32, " ")
        "arrowup", "up" -> CdpKeySpec("ArrowUp", "ArrowUp", 38)
        "arrowdown", "down" -> CdpKeySpec("ArrowDown", "ArrowDown", 40)
        "arrowleft", "left" -> CdpKeySpec("ArrowLeft", "ArrowLeft", 37)
        "arrowright", "right" -> CdpKeySpec("ArrowRight", "ArrowRight", 39)
        "home" -> CdpKeySpec("Home", "Home", 36)
        "end" -> CdpKeySpec("End", "End", 35)
        "pageup" -> CdpKeySpec("PageUp", "PageUp", 33)
        "pagedown" -> CdpKeySpec("PageDown", "PageDown", 34)
        else -> null
    }

    suspend fun pressKey(conn: CdpConnection, sessionId: String, rawKey: String): Boolean {
        val spec = resolveKey(rawKey) ?: return false
        conn.send(
            "Input.dispatchKeyEvent",
            buildJsonObject {
                put("type", "rawKeyDown")
                put("key", spec.key)
                put("code", spec.code)
                put("windowsVirtualKeyCode", spec.vk)
                put("nativeVirtualKeyCode", spec.vk)
                spec.text?.let { put("text", it); put("unmodifiedText", it) }
            },
            sessionId = sessionId,
        )
        if (spec.text != null && spec.key == " ") {
            conn.send(
                "Input.dispatchKeyEvent",
                buildJsonObject {
                    put("type", "char")
                    put("text", spec.text)
                    put("unmodifiedText", spec.text)
                },
                sessionId = sessionId,
            )
        }
        conn.send(
            "Input.dispatchKeyEvent",
            buildJsonObject {
                put("type", "keyUp")
                put("key", spec.key)
                put("code", spec.code)
                put("windowsVirtualKeyCode", spec.vk)
                put("nativeVirtualKeyCode", spec.vk)
            },
            sessionId = sessionId,
        )
        return true
    }

    suspend fun clickNormalized(
        conn: CdpConnection,
        sessionId: String,
        viewportW: Int,
        viewportH: Int,
        normX: Float,
        normY: Float,
        holdMs: Long = 28L,
        clickCount: Int = 1,
    ): Boolean {
        if (viewportW <= 0 || viewportH <= 0 || !normX.isFinite() || !normY.isFinite()) return false
        val x = (normX.coerceIn(0f, 1f) * viewportW).coerceIn(1f, (viewportW - 1).coerceAtLeast(1).toFloat())
        val y = (normY.coerceIn(0f, 1f) * viewportH).coerceIn(1f, (viewportH - 1).coerceAtLeast(1).toFloat())
        mouseEvent(conn, sessionId, "mouseMoved", x, y, button = "none", buttons = 0, clickCount = 0)
        mouseEvent(conn, sessionId, "mousePressed", x, y, button = "left", buttons = 1, clickCount = clickCount)
        delay(holdMs.coerceIn(16L, 2500L))
        mouseEvent(conn, sessionId, "mouseReleased", x, y, button = "left", buttons = 0, clickCount = clickCount)
        return true
    }

    suspend fun doubleClickNormalized(
        conn: CdpConnection,
        sessionId: String,
        viewportW: Int,
        viewportH: Int,
        normX: Float,
        normY: Float,
    ): Boolean {
        val ok1 = clickNormalized(conn, sessionId, viewportW, viewportH, normX, normY, holdMs = 24L, clickCount = 1)
        delay(80L)
        val ok2 = clickNormalized(conn, sessionId, viewportW, viewportH, normX, normY, holdMs = 24L, clickCount = 2)
        return ok1 || ok2
    }

    suspend fun swipeNormalized(
        conn: CdpConnection,
        sessionId: String,
        viewportW: Int,
        viewportH: Int,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        durationMs: Long,
    ): Boolean {
        if (viewportW <= 0 || viewportH <= 0) return false
        val sx = (fromX.coerceIn(0f, 1f) * viewportW).coerceIn(1f, (viewportW - 1).toFloat())
        val sy = (fromY.coerceIn(0f, 1f) * viewportH).coerceIn(1f, (viewportH - 1).toFloat())
        val ex = (toX.coerceIn(0f, 1f) * viewportW).coerceIn(1f, (viewportW - 1).toFloat())
        val ey = (toY.coerceIn(0f, 1f) * viewportH).coerceIn(1f, (viewportH - 1).toFloat())
        val clamped = durationMs.coerceIn(100L, 2000L)
        val steps = (clamped / 16L).toInt().coerceIn(5, 60)
        val stepDelay = clamped / steps
        mouseEvent(conn, sessionId, "mouseMoved", sx, sy, button = "none", buttons = 0, clickCount = 0)
        mouseEvent(conn, sessionId, "mousePressed", sx, sy, button = "left", buttons = 1, clickCount = 1)
        for (i in 1..steps) {
            delay(stepDelay)
            val t = i.toFloat() / steps
            val eased = (0.5 - 0.5 * cos(PI * t)).toFloat()
            val cx = sx + (ex - sx) * eased
            val cy = sy + (ey - sy) * eased
            mouseEvent(conn, sessionId, "mouseMoved", cx, cy, button = "left", buttons = 1, clickCount = 0)
        }
        mouseEvent(conn, sessionId, "mouseReleased", ex, ey, button = "left", buttons = 0, clickCount = 1)
        return true
    }

    private suspend fun mouseEvent(
        conn: CdpConnection,
        sessionId: String,
        type: String,
        x: Float,
        y: Float,
        button: String,
        buttons: Int,
        clickCount: Int,
    ) {
        conn.send(
            "Input.dispatchMouseEvent",
            buildJsonObject {
                put("type", type)
                put("x", x.roundToInt())
                put("y", y.roundToInt())
                put("button", button)
                put("buttons", buttons)
                put("clickCount", clickCount)
            },
            sessionId = sessionId,
        )
    }
}

internal data class CdpShotFile(
    val file: File,
    val viewportWidth: Int,
    val viewportHeight: Int,
)

internal object CdpScreenshotProcessor {
    private const val MAX_EDGE = 1280
    private const val MAX_KEEP = 20

    suspend fun saveFromBase64(
        base64Data: String,
        shotDir: File,
        viewportWidth: Int,
        viewportHeight: Int,
        grid: Boolean,
        quality: Int,
    ): CdpShotFile? = withContext(Dispatchers.IO) {
        val raw = runCatching { Base64.getDecoder().decode(base64Data) }.getOrNull() ?: return@withContext null
        val src = ImageIO.read(ByteArrayInputStream(raw)) ?: return@withContext null
        val scale = (MAX_EDGE.toFloat() / maxOf(src.width, src.height)).coerceAtMost(1f)
        val outW = (src.width * scale).roundToInt().coerceAtLeast(1)
        val outH = (src.height * scale).roundToInt().coerceAtLeast(1)
        val outImg = BufferedImage(outW, outH, BufferedImage.TYPE_INT_RGB)
        val g = outImg.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = Color.WHITE
            g.fillRect(0, 0, outW, outH)
            g.drawImage(src, 0, 0, outW, outH, null)
            if (grid) drawCoordinateGrid(g, outW, outH)
        } finally {
            g.dispose()
        }

        shotDir.mkdirs()
        pruneOldShots(shotDir)
        val file = File(shotDir, "shot_${System.currentTimeMillis()}.jpg")
        val clampedQ = quality.coerceIn(40, 95) / 100f
        val writer = ImageIO.getImageWritersByFormatName("jpg").next()
        try {
            val param = writer.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = clampedQ
            }
            ImageIO.createImageOutputStream(file).use { ios ->
                writer.output = ios
                writer.write(null, IIOImage(outImg, null, null), param)
            }
        } finally {
            writer.dispose()
        }
        CdpShotFile(file, viewportWidth = viewportWidth, viewportHeight = viewportHeight)
    }

    private fun drawCoordinateGrid(g: java.awt.Graphics2D, width: Int, height: Int) {
        val fontSize = (minOf(width, height) * 0.024f).coerceIn(13f, 20f).roundToInt()
        g.font = Font(Font.SANS_SERIF, Font.BOLD, fontSize)
        val fm = g.fontMetrics
        val lineColor = Color(220, 38, 38, 120)
        val bgColor = Color(20, 20, 24, 175)
        for (step in 1..9) {
            val coord = "${step * 100}"
            val x = (width * (step / 10f)).roundToInt()
            val y = (height * (step / 10f)).roundToInt()
            g.color = lineColor
            g.stroke = BasicStroke(1.5f)
            g.drawLine(x, 0, x, height)
            g.drawLine(0, y, width, y)
            drawLabel(g, fm, coord, x + 4, fm.ascent + 4, bgColor)
            drawLabel(g, fm, coord, 4, y - 4, bgColor)
        }
    }

    private fun drawLabel(g: java.awt.Graphics2D, fm: java.awt.FontMetrics, text: String, x: Int, y: Int, bg: Color) {
        val tw = fm.stringWidth(text)
        val th = fm.ascent
        g.color = bg
        g.fillRect(x - 2, y - th, tw + 6, th + 4)
        g.color = Color.WHITE
        g.drawString(text, x + 1, y)
    }

    private fun pruneOldShots(dir: File) {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_KEEP).forEach { runCatching { it.delete() } }
    }
}
