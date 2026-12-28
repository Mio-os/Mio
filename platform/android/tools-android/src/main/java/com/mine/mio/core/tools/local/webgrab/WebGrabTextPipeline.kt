package com.mine.mio.core.tools.local.webgrab

import com.mine.mio.core.model.log.MineLog
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

// 对外公开的网页正文格式（供 url_content 与 core:browser 的 browser_read 共用，零重复实现）。
enum class WebGrabTextFormat(val wire: String) {
    MARKDOWN("markdown"),
    HTML("html"),
    TEXT("text");

    fun toGrabFormat(): GrabFormat = when (this) {
        MARKDOWN -> GrabFormat.MARKDOWN
        HTML -> GrabFormat.HTML
        TEXT -> GrabFormat.TEXT
    }

    companion object {
        fun parse(raw: String?): WebGrabTextFormat? = when (GrabFormat.parse(raw)) {
            GrabFormat.MARKDOWN -> MARKDOWN
            GrabFormat.HTML -> HTML
            GrabFormat.TEXT -> TEXT
            else -> null
        }
    }
}

sealed interface WebGrabTextResult {
    data class Ok(val text: String, val totalChars: Int, val truncated: Boolean) : WebGrabTextResult
    data class Fail(val reason: String) : WebGrabTextResult
}

// 供 core:tools-android 与 core:browser 复用的文本后处理与 Turndown 加载门面（底层直走 WebGrabFilter / WebGrabJsUnescape）。
object WebGrabTextPipeline {
    private val turndownCache = AtomicReference<String?>(null)

    // 从 classpath 资源读取 turndown.js（Android APK 与纯 JVM 均可用，无需 Context）。
    fun loadTurndown(): String {
        turndownCache.get()?.let { return it }
        val text = try {
            val stream = WebGrabTextPipeline::class.java.classLoader?.getResourceAsStream("turndown.js")
                ?: error("classpath 缺少 turndown.js")
            stream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }
        } catch (e: Throwable) {
            MineLog.e("WebGrabPipeline", "读取 turndown.js 失败", e)
            ""
        }
        turndownCache.set(text)
        return text
    }

    fun decodeJsString(raw: String): String = WebGrabJsUnescape.decode(raw)

    fun validateSlice(spec: String?): String? = try {
        WebGrabFilter.parseSlice(spec)
        null
    } catch (e: IllegalArgumentException) {
        e.message ?: "slice 参数非法"
    }

    fun compose(
        raw: String,
        format: WebGrabTextFormat,
        sliceSpec: String?,
        script: String?,
        maxChars: Int = 24_000,
    ): WebGrabTextResult {
        val slice = try {
            WebGrabFilter.parseSlice(sliceSpec)
        } catch (e: IllegalArgumentException) {
            return WebGrabTextResult.Fail(e.message ?: "slice 参数非法")
        }
        val cleaned = if (format == WebGrabTextFormat.MARKDOWN) WebGrabFilter.tidyMarkdown(raw) else raw
        if (cleaned.isBlank()) return WebGrabTextResult.Fail("页面内容为空")
        val total = cleaned.length
        val (sliced, _) = WebGrabFilter.slice(cleaned, slice)
        val filtered = if (!script.isNullOrBlank()) {
            try {
                WebGrabFilter.applyScript(sliced, script)
            } catch (e: IllegalArgumentException) {
                return WebGrabTextResult.Fail(e.message ?: "script 参数非法")
            }
        } else sliced
        if (filtered.isBlank()) {
            return WebGrabTextResult.Fail("script 未匹配到任何内容（script=$script，参与匹配 ${sliced.length} 字符）")
        }
        val limit = maxChars.coerceIn(500, 80_000)
        val truncated = filtered.length > limit
        val finalText = if (truncated) filtered.substring(0, limit) else filtered
        return WebGrabTextResult.Ok(finalText, totalChars = total, truncated = truncated)
    }
}
