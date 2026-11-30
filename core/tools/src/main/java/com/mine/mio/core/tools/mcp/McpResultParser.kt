package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.tool.McpAppResource
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.McpAppUiMeta
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.net.URI
import java.util.Base64
import java.util.Locale
import com.mine.mio.core.domain.coroutines.runSuspendCatching

private const val MAX_MCP_APP_PAYLOAD_CHARS = 128 * 1024

// MCP 工具声明、调用结果与 MCP Apps 资源解析器：支持 annotations 映射、_meta.ui 元数据、
// 多模态内容块（text/image/audio/resource/resource_link）与 structuredContent。
internal object McpResultParser {

    fun parseToolDefinitions(serverId: String, toolsArray: List<JsonElement>): List<ToolDefinition> =
        toolsArray.mapNotNull { elem ->
            val o = elem.obj() ?: return@mapNotNull null
            val name = o["name"]?.str()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val annotations = o["annotations"].obj()
            val access = deriveAccess(annotations)
            val mcpUi = parseMcpUiMeta(o, annotations)
            ToolDefinition(
                name = name,
                description = o["description"]?.str().orEmpty(),
                inputSchema = o["inputSchema"]?.obj() ?: buildJsonObject { put("type", "object") },
                source = ToolSource.MCP,
                group = serverId,
                access = access,
                mcpUi = mcpUi,
            )
        }

    fun parseMcpAppPart(
        serverId: String,
        toolName: String,
        mcpUi: McpAppUiMeta?,
        arguments: JsonObject,
        rawResult: JsonElement,
        parsed: ToolResultContent,
    ): ChatMessagePart.McpApp? {
        if (mcpUi == null || !mcpUi.hasUiResource || parsed.isError) return null
        val rawArgs = arguments.toString().let { if (it.length <= MAX_MCP_APP_PAYLOAD_CHARS) it else "{}" }
        val rawRes = rawResult.toString()
        val safeRes = if (rawRes.length <= MAX_MCP_APP_PAYLOAD_CHARS) rawRes else buildJsonObject {
            put("content", buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", parsed.text.take(MAX_MCP_APP_PAYLOAD_CHARS - 256))
                })
            })
        }.toString()
        return ChatMessagePart.McpApp(
            serverId = serverId,
            toolName = toolName,
            resourceUri = mcpUi.resourceUri,
            title = mcpUi.title.ifBlank { toolName },
            arguments = rawArgs,
            resultJson = safeRes,
        )
    }

    // 解析 resources/read 结果，提取 MCP App HTML 正文与 _meta.ui.csp 放行域名集合。
    fun parseResourceRead(uri: String, result: JsonElement): McpAppResource {
        val obj = result.obj() ?: throw McpException(-1, "resources/read 返回为空：$uri")
        val item = obj["contents"]?.arr()?.firstOrNull { it.obj() != null }?.obj()
            ?: throw McpException(-1, "resources/read 缺少 contents：$uri")
        val html = item["text"]?.str() ?: item["blob"]?.str()?.let { b64 ->
            runCatching { String(Base64.getDecoder().decode(b64), Charsets.UTF_8) }.getOrNull()
        } ?: throw McpException(-1, "MCP App 资源缺少 HTML 正文：$uri")
        val mimeType = item["mimeType"]?.str()?.takeIf { it.isNotBlank() } ?: McpJsonRpc.MCP_APP_MIME
        val csp = item["_meta"]?.obj()?.get("ui")?.obj()?.get("csp")?.obj()
            ?: obj["_meta"]?.obj()?.get("ui")?.obj()?.get("csp")?.obj()
        return McpAppResource(
            uri = item["uri"]?.str()?.takeIf { it.isNotBlank() } ?: uri,
            html = html,
            mimeType = mimeType,
            connectDomains = extractCspHosts(csp?.get("connectDomains")),
            resourceDomains = extractCspHosts(csp?.get("resourceDomains")),
        )
    }

    private fun parseMcpUiMeta(toolObj: JsonObject, annotations: JsonObject?): McpAppUiMeta? {
        val meta = toolObj["_meta"].obj() ?: return null
        val uiObj = meta["ui"].obj()
        val uri = uiObj?.get("resourceUri")?.str()?.trim()?.takeIf { it.isNotEmpty() }
            ?: meta["ui/resourceUri"]?.str()?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
        val visibility = uiObj?.get("visibility")?.arr()
            ?.mapNotNull { it.str()?.trim()?.lowercase(Locale.ROOT)?.takeIf { v -> v.isNotEmpty() } }
            ?.toSet()
            .orEmpty()
        if (uri.isEmpty() && visibility.isEmpty()) return null
        val title = toolObj["title"]?.str()?.trim()?.takeIf { it.isNotEmpty() }
            ?: annotations?.get("title")?.str()?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
        return McpAppUiMeta(resourceUri = uri, visibility = visibility, title = title)
    }

    private fun extractCspHosts(element: JsonElement?): Set<String> =
        element?.arr()?.mapNotNull { item ->
            val raw = item.str()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            normalizeCspHost(raw)
        }?.toSet().orEmpty()

    private fun normalizeCspHost(raw: String): String? {
        if (raw.contains('*')) return null
        val candidate = if (raw.contains("://")) raw else "https://$raw"
        return runCatching { URI(candidate).host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } }.getOrNull()
    }

    // 解析 tools/call 结果（兼容常规结果与 tasks 完成后的内联 result）。
    // image 块在注入 MediaRepository 时持久化入本地图库（按 SHA-256 去重），仅未注入时退回 imageOutDir。
    suspend fun parseToolResult(
        result: JsonElement,
        imageOutDir: File? = null,
        media: MediaRepository? = null,
    ): ToolResultContent {
        val obj = result.obj() ?: return ToolResultContent(result.str().orEmpty())
        val isError = obj["isError"]?.bool() ?: false
        val textParts = mutableListOf<String>()
        val imageUris = mutableListOf<String>()

        for (item in obj["content"]?.arr().orEmpty()) {
            val block = item.obj() ?: continue
            when (block["type"]?.str()) {
                "text", null -> block["text"]?.str()?.let(textParts::add)
                "image" -> handleImageBlock(block, imageOutDir, media, textParts, imageUris)
                "audio" -> handleAudioBlock(block, textParts)
                "resource_link" -> handleResourceLink(block, textParts)
                "resource" -> handleEmbeddedResource(block, textParts)
                else -> block["text"]?.str()?.let(textParts::add) ?: textParts.add(block.toString())
            }
        }

        val structured = obj["structuredContent"]
        if (structured != null && textParts.isEmpty()) {
            textParts.add(structured.toString())
        } else if (structured != null) {
            val structuredStr = structured.toString()
            if (textParts.none { it.contains(structuredStr) }) {
                textParts.add(structuredStr)
            }
        }

        return ToolResultContent(
            text = textParts.joinToString("\n"),
            isError = isError,
            images = imageUris,
            modelImages = imageUris,
        )
    }

    // 保留 MCP 工具注解语义到 ToolDefinition.access；SessionToolPolicy 仍按 ToolSource.MCP 守卫外部信任边界。
    private fun deriveAccess(annotations: JsonObject?): ToolAccess {
        if (annotations == null) return ToolAccess.UNKNOWN
        val readOnly = annotations["readOnlyHint"]?.bool() == true
        val destructive = annotations["destructiveHint"]?.bool() == true
        return when {
            destructive -> ToolAccess.CHANGE
            readOnly -> ToolAccess.READ
            else -> ToolAccess.UNKNOWN
        }
    }

    private suspend fun handleImageBlock(
        block: JsonObject,
        imageOutDir: File?,
        media: MediaRepository?,
        textParts: MutableList<String>,
        imageUris: MutableList<String>,
    ) {
        val mime = block["mimeType"]?.str().orEmpty().ifBlank { "image/png" }
        val base64 = block["data"]?.str().orEmpty()
        val savedUri = if (base64.isNotBlank()) saveBase64Image(base64, mime, media, imageOutDir) else null
        if (savedUri != null) {
            imageUris.add(savedUri)
            textParts.add("[image: $mime]")
        } else {
            textParts.add("[image: $mime, ${base64.length} chars]")
        }
    }

    private fun handleAudioBlock(block: JsonObject, textParts: MutableList<String>) {
        val mime = block["mimeType"]?.str().orEmpty().ifBlank { "audio/wav" }
        val bytes = runCatching { Base64.getDecoder().decode(block["data"]?.str().orEmpty()).size }.getOrDefault(0)
        textParts.add("[audio: $mime, $bytes bytes]")
    }

    private fun handleResourceLink(block: JsonObject, textParts: MutableList<String>) {
        val name = block["title"]?.str() ?: block["name"]?.str() ?: "resource"
        val uri = block["uri"]?.str().orEmpty()
        val mime = block["mimeType"]?.str()?.let { " ($it)" }.orEmpty()
        val desc = block["description"]?.str()?.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
        textParts.add("[resource: $name <$uri>$mime$desc]")
    }

    private fun handleEmbeddedResource(block: JsonObject, textParts: MutableList<String>) {
        val res = block["resource"].obj() ?: return
        val uri = res["uri"]?.str().orEmpty()
        val text = res["text"]?.str()
        if (text != null) {
            textParts.add(if (uri.isNotBlank()) "[$uri]\n$text" else text)
        } else {
            val mime = res["mimeType"]?.str().orEmpty().ifBlank { "application/octet-stream" }
            textParts.add("[binary resource: $uri ($mime)]")
        }
    }

    private suspend fun saveBase64Image(
        base64: String,
        mime: String,
        media: MediaRepository?,
        outDir: File?,
    ): String? {
        val bytes = runSuspendCatching { Base64.getDecoder().decode(base64) }.getOrNull()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val ext = when (mime.lowercase(Locale.ROOT)) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "png"
        }
        if (media != null) {
            return try {
                media.importImage(ImageBytes { it.write(bytes) }, "mcp.$ext")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
        val dir = outDir ?: return null
        return runSuspendCatching {
            if (!dir.exists() && !dir.mkdirs() && !dir.exists()) return null
            val suffix = String.format(Locale.ROOT, "%04x", (0..0xFFFF).random())
            val file = File(dir, "mcp_${System.currentTimeMillis()}_$suffix.$ext")
            file.writeBytes(bytes)
            "file://" + file.absolutePath
        }.getOrNull()
    }
}
