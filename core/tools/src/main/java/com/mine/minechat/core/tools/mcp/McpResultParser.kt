package com.mine.minechat.core.tools.mcp

import com.mine.minechat.core.model.ToolAccess
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.Base64
import java.util.Locale

// MCP 工具声明与调用结果解析器：支持 annotations 映射、多模态内容块（text/image/audio/resource/resource_link）与 structuredContent。
internal object McpResultParser {

    fun parseToolDefinitions(serverId: String, toolsArray: List<JsonElement>): List<ToolDefinition> =
        toolsArray.mapNotNull { elem ->
            val o = elem.obj() ?: return@mapNotNull null
            val name = o["name"]?.str()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val annotations = o["annotations"].obj()
            val access = deriveAccess(annotations)
            ToolDefinition(
                name = name,
                description = o["description"]?.str().orEmpty(),
                inputSchema = o["inputSchema"]?.obj() ?: buildJsonObject { put("type", "object") },
                source = ToolSource.MCP,
                group = serverId,
                access = access,
            )
        }

    // 解析 tools/call 结果（兼容常规结果与 tasks 完成后的内联 result）。
    fun parseToolResult(result: JsonElement, imageOutDir: File? = null): ToolResultContent {
        val obj = result.obj() ?: return ToolResultContent(result.str().orEmpty())
        val isError = obj["isError"]?.bool() ?: false
        val textParts = mutableListOf<String>()
        val imageUris = mutableListOf<String>()

        for (item in obj["content"]?.arr().orEmpty()) {
            val block = item.obj() ?: continue
            when (block["type"]?.str()) {
                "text", null -> block["text"]?.str()?.let(textParts::add)
                "image" -> handleImageBlock(block, imageOutDir, textParts, imageUris)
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

    private fun handleImageBlock(
        block: JsonObject,
        imageOutDir: File?,
        textParts: MutableList<String>,
        imageUris: MutableList<String>,
    ) {
        val mime = block["mimeType"]?.str().orEmpty().ifBlank { "image/png" }
        val base64 = block["data"]?.str().orEmpty()
        val savedUri = if (imageOutDir != null && base64.isNotBlank()) saveBase64Image(base64, mime, imageOutDir) else null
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

    private fun saveBase64Image(base64: String, mime: String, outDir: File): String? = runCatching {
        val bytes = Base64.getDecoder().decode(base64)
        if (bytes.isEmpty()) return null
        if (!outDir.exists() && !outDir.mkdirs() && !outDir.exists()) return null
        val ext = when (mime.lowercase(Locale.ROOT)) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "png"
        }
        val suffix = String.format(Locale.ROOT, "%04x", (0..0xFFFF).random())
        val file = File(outDir, "mcp_${System.currentTimeMillis()}_$suffix.$ext")
        file.writeBytes(bytes)
        "file://" + file.absolutePath
    }.getOrNull()
}
