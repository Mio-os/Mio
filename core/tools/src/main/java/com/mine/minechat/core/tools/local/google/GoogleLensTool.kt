package com.mine.minechat.core.tools.local.google

import android.content.Context
import android.util.Base64
import com.mine.minechat.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.tools.local.webgrab.GrabOutcome
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

// 谷歌识图（以图搜图）：AI 描述 + 视觉匹配 + 相似商品。
// 双通道（D5）：公网 URL → uploadbyurl 直取（稳）；本地路径/base64 → DataTransfer 上传流（脆，后验）。
internal class GoogleLensTool(
    private val appContext: Context,
    private val grabber: GoogleGrabber,
    private val bases: List<File>,
) : Tool {

    override val definition = ToolDefinition(
        name = "google_lens",
        description = "谷歌识图（以图搜图）：识别图片内容并返回 AI 描述、视觉匹配结果与相似商品。" +
            "image_source 优先传公网图片直链 URL（最稳）；也支持本地文件路径或 base64 图片数据。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("image_source", buildJsonObject {
                        put("type", "string")
                        put("description", "公网图片 URL（推荐，须可直接访问）、本地文件路径或 base64 图片数据")
                    })
                },
            )
            put("required", buildJsonArray { add("image_source") })
        },
        source = ToolSource.LOCAL,
        group = GOOGLE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val source = jsonStr(arguments["image_source"])
        if (source.isBlank()) return fail("未提供 image_source")

        // URL 通道：uploadbyurl 直取，与普通结构化抓取同链（含缓存/冷却/风控识别）。
        if (source.startsWith("http://") || source.startsWith("https://")) {
            return grabber.grabStructured("lens|$source", GoogleUrl.lensByUrl(source), GoogleScript.lens()) {
                GoogleJson.formatLensOrNull(it)
            }
        }

        // 上传通道：本地路径 / base64 → Lens 上传会话。
        val bytes = resolveImageBytes(source)
            ?: return fail("图片未找到或无法解码（支持公网 URL / 本地路径 / base64）：$source")
        return when (val outcome = GoogleLensUploader.uploadAndExtract(appContext, bytes)) {
            is GrabOutcome.Fail -> fail(outcome.message)
            is GrabOutcome.Ok -> {
                GoogleJson.blockedMessage(outcome.finalUrl, outcome.text)?.let { return fail(it) }
                val formatted = GoogleJson.formatLensOrNull(outcome.text)
                if (formatted == null) {
                    ToolResultContent(GoogleJson.fallbackText(GoogleJson.rawOf(outcome.text)))
                } else {
                    ToolResultContent(formatted)
                }
            }
        }
    }

    // 图片来源解析：data:URL / 裸 base64 → 字节；否则按本地路径（绝对 → bases 逐级拼接）。
    private fun resolveImageBytes(source: String): ByteArray? {
        val b64 = base64Of(source)
        if (b64 != null) {
            return runCatching { Base64.decode(b64, Base64.DEFAULT) }
                .takeIf { it.getOrNull()?.isNotEmpty() == true }?.getOrNull()
        }
        val trimmed = source.trim()
        if (trimmed.isEmpty()) return null
        val candidates = buildList {
            add(File(trimmed))
            bases.forEach { base -> add(File(base, trimmed)) }
        }
        for (f in candidates) {
            if (f.isFile && f.length() in 1..MAX_LOCAL_BYTES) {
                runCatching { f.readBytes() }.getOrNull()?.let { return it }
            }
        }
        return null
    }

    // base64 识别：data:image/…;base64,xxx 前缀或无空白、足够长的裸 base64 串。
    private fun base64Of(source: String): String? {
        val s = source.trim()
        if (s.startsWith("data:")) {
            val idx = s.indexOf("base64,")
            if (idx >= 0) return s.substring(idx + "base64,".length).trim().ifEmpty { null }
            return null
        }
        if (s.length < 128 || s.any { it.isWhitespace() }) return null
        return if (BASE64_RE.matches(s)) s else null
    }

    private fun fail(message: String): ToolResultContent = ToolResultContent("❌ $message", isError = true)

    private companion object {
        // 本地图上限：与会话上传通道同款 8MB。
        const val MAX_LOCAL_BYTES = 8L * 1024 * 1024

        val BASE64_RE = Regex("^[A-Za-z0-9+/]+={0,2}$")
    }
}
