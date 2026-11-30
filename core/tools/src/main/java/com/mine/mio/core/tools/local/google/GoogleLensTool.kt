package com.mine.mio.core.tools.local.google

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaReferencePrefix
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.tools.local.resolvePermittedImage
import java.io.File
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

/**
 * 谷歌识图（以图搜图）：AI 概览 + 视觉匹配 + 相似商品。
 * - 自动兼容公网 URL、`mio-image://v1/...` 图库引用、`file://`、工作区/上传本地路径与 base64；
 * - 省略 `image_source`（或传 `latest`）时自动取当前会话最近一条带图消息的图片；
 * - 已配置 R2 云存储时自动把图库/本地图转为公网直链走最稳的 `uploadbyurl`，否则走浏览器上传通道。
 */
internal class GoogleLensTool(
    private val grabber: GoogleGrabber,
    private val bases: List<File>,
    private val media: MediaRepository?,
    private val messages: MessageRepository?,
) : Tool {

    override val definition = ToolDefinition(
        name = "google_lens",
        description = "使用 Google Lens 以图搜索，返回图像概览、视觉匹配和商品结果。支持直接搜用户刚刚发来的图片（可省略 image_source）、公网 URL、mio-image:// 图库引用、本地文件路径或 base64。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("image_source", buildJsonObject {
                        put("type", "string")
                        put("description", "可选：公网图片 URL、mio-image:// 图库引用、本地文件路径或 base64；省略或传 latest 时自动搜索当前对话最近一张图片")
                    })
                },
            )
            put("required", buildJsonArray { })
        },
        source = ToolSource.LOCAL,
        group = GOOGLE_TOOL_ID,
        access = ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val rawSource = jsonStr(arguments["image_source"]).trim()
        val effectiveSource = if (rawSource.isEmpty() || rawSource.equals("latest", ignoreCase = true)) {
            latestSessionImageReference(call.sessionId)
                ?: return fail("未提供 image_source，且当前会话中没有找到可搜索的图片")
        } else {
            rawSource
        }

        // 1. 公网 URL 直走 uploadbyurl（最稳）
        if (isHttpUrl(effectiveSource)) {
            return searchByPublicUrl(effectiveSource)
        }

        // 2. 图库引用（mio-image:// / mio-media://）：优先尝试 R2 公网中转，不可用则取本地原图上传
        if (isMediaReference(effectiveSource)) {
            tryOutboundPublicUrl(effectiveSource)?.let { publicUrl ->
                return searchByPublicUrl(publicUrl)
            }
            val localFile = runSuspendCatching { media?.localCopy(effectiveSource) }.getOrNull()
                ?.takeIf { it.isFile && it.length() in 1..MAX_LOCAL_BYTES }
                ?: return fail("图库图片不存在或无法读取：$effectiveSource")
            val bytes = withContext(Dispatchers.IO) { runSuspendCatching { localFile.readBytes() }.getOrNull() }
                ?: return fail("无法读取图库图片：$effectiveSource")
            return grabber.uploadAndFormatLens(bytes)
        }

        // 3. 本地文件或 base64：若已配 R2 云存储，先入库取公网直链；否则直接走浏览器文件上传
        val bytes = withContext(Dispatchers.IO) { resolveImageBytes(effectiveSource, call) }
            ?: return fail("图片未找到或无法解码（支持公网 URL / mio-image:// / 本地路径 / base64）：$effectiveSource")
        tryRelayBytesToPublicUrl(bytes)?.let { publicUrl ->
            return searchByPublicUrl(publicUrl)
        }
        return grabber.uploadAndFormatLens(bytes)
    }

    private suspend fun searchByPublicUrl(url: String): ToolResultContent =
        grabber.grabStructured("lens|$url", GoogleUrl.lensByUrl(url), GoogleScript.lens()) {
            GoogleJson.formatLensOrNull(it)
        }

    private suspend fun latestSessionImageReference(sessionId: String): String? {
        val repo = messages ?: return null
        if (sessionId.isBlank()) return null
        val timeline = runSuspendCatching { repo.getTimeline(sessionId) }.getOrNull() ?: return null
        for (msg in timeline.messages.asReversed()) {
            val img = msg.parts.asReversed().firstOrNull { it is ChatMessagePart.Image } as? ChatMessagePart.Image
            if (img != null && img.url.isNotBlank()) return img.url.trim()
        }
        return null
    }

    private suspend fun tryOutboundPublicUrl(reference: String): String? {
        val repo = media ?: return null
        if (!repo.settings.value.connected) return null
        return runSuspendCatching { repo.outboundImageUrl(reference) }.getOrNull()?.takeIf(::isHttpUrl)
    }

    private suspend fun tryRelayBytesToPublicUrl(bytes: ByteArray): String? {
        val repo = media ?: return null
        if (!repo.settings.value.connected) return null
        val ref = runSuspendCatching {
            repo.importImage(ImageBytes { out -> out.write(bytes) }, "lens_query.jpg")
        }.getOrNull() ?: return null
        return runSuspendCatching { repo.outboundImageUrl(ref) }.getOrNull()?.takeIf(::isHttpUrl)
    }

    private fun resolveImageBytes(source: String, call: ToolCallContext): ByteArray? {
        val b64 = base64Of(source)
        if (b64 != null) {
            return runCatching { Base64.getMimeDecoder().decode(b64) }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() && it.size <= MAX_LOCAL_BYTES }
        }
        val permitted = resolvePermittedImage(source, bases, call)
        if (permitted != null && permitted.isFile && permitted.length() in 1..MAX_LOCAL_BYTES) {
            return runCatching { permitted.readBytes() }.getOrNull()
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

    private fun isHttpUrl(raw: String): Boolean =
        raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)

    private fun isMediaReference(raw: String): Boolean =
        raw.startsWith(LibraryImageReferencePrefix) || raw.startsWith(MediaReferencePrefix)

    private fun fail(message: String): ToolResultContent = ToolResultContent("❌ $message", isError = true)

    private companion object {
        const val MAX_LOCAL_BYTES = 8L * 1024 * 1024
        val BASE64_RE = Regex("^[A-Za-z0-9+/]+={0,2}$")
    }
}
