package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId

private const val MAX_READ_PATHS = 20

/**
 * `memory_read`（方案 D3，R1 零隐式注入：记忆只经显式工具通道，永不进 prompt 管线）。
 * 缺省读 = 现场卡全文 + 全局清单两段；带 paths = "scene" 卡 / 具体文件全文（附 version）。
 * 全失败态可读文本绝不抛（knowledge/workenv 纪律）。
 */
class MemoryReadTool internal constructor(
    private val resolver: SceneResolver,
    private val memoryRepo: MemoryRepository,
) : Tool {

    constructor(
        selection: ChatSelection,
        messageRepo: MessageRepository,
        memoryRepo: MemoryRepository,
    ) : this(SelectionSceneResolver(selection, messageRepo), memoryRepo)

    override val definition = ToolDefinition(
        name = "memory_read",
        description = "读取记忆。不带参数时返回当前会话的现场状态卡和全局记忆清单；" +
            "带 paths 时读取具体内容：\"scene\" = 现场状态卡，\"/profile.md\" 等路径 = 全局记忆文件全文。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "paths",
                        buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject { put("type", "string") })
                            put("maxItems", MAX_READ_PATHS)
                            put("description", "要读取的路径列表；缺省返回现场卡 + 记忆清单")
                        },
                    )
                },
            )
        },
        source = ToolSource.LOCAL,
        group = MEMORY_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = withContext(Dispatchers.IO) {
        val paths = parsePaths(arguments)
        if (paths == null) defaultRead() else readPaths(paths)
    }

    /** 缺省读：现场卡全文 + 全局清单两段（方案 D3）。 */
    private suspend fun defaultRead(): ToolResultContent {
        val builder = StringBuilder()
        builder.append("<memory_scene_card>\n")
        val session = resolver.sessionId()
        val card = session?.let { memoryRepo.readSceneCard(it, resolver.ancestorsOf(it)) }
        builder.append(card?.content?.trim().orEmpty().ifEmpty { "(尚无现场状态卡——新对话或还没整理过)" })
        builder.append("\n</memory_scene_card>\n\n")
        builder.append("<memory_listing>\n")
        val files = memoryRepo.getFiles(MemoryScope.global())
        if (files.isEmpty()) {
            builder.append("(no files yet)\n")
        } else {
            files.forEach { builder.appendLine(it.toListingLine()) }
        }
        builder.append("</memory_listing>")
        return ToolResultContent(builder.toString())
    }

    private suspend fun readPaths(paths: List<String>): ToolResultContent {
        val session = resolver.sessionId()
        val builder = StringBuilder()
        val notFound = mutableListOf<String>()
        for (raw in paths) {
            when (raw.trim()) {
                SCENE_PSEUDO_PATH -> {
                    val card = session?.let { memoryRepo.readSceneCard(it, resolver.ancestorsOf(it)) }
                    if (card == null) {
                        notFound += SCENE_PSEUDO_PATH
                    } else {
                        builder.append("<scene_card anchor=\"${card.anchorMessageId}\">\n")
                        builder.append(card.content.trim())
                        builder.append("\n</scene_card>\n\n")
                    }
                }
                else -> {
                    val file = memoryRepo.getFile(MemoryScope.global(), raw)
                    if (file == null) {
                        notFound += raw
                    } else {
                        builder.append("<memory_file path=\"${file.path}\" version=\"${file.version}\">\n")
                        builder.append(file.content.trim())
                        builder.append("\n</memory_file>\n\n")
                    }
                }
            }
        }
        if (notFound.isNotEmpty()) builder.append("not_found: ${notFound.joinToString(", ")}")
        return ToolResultContent(builder.toString().trim())
    }

    private fun parsePaths(arguments: JsonObject): List<String>? {
        val value = arguments["paths"] ?: return null
        // 有些模型只读一个文件时会直接传字符串
        return when (value) {
            is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> listOfNotNull(value.contentOrNull)
            else -> emptyList()
        }.take(MAX_READ_PATHS).ifEmpty { null }
    }

    private fun MemoryFile.toListingLine(): String = buildString {
        append(path)
        append(" | ")
        append(title.ifEmpty { "(无标题)" })
        if (description.isNotBlank()) {
            append(" | ")
            append(description)
        }
        if (aliases.isNotEmpty()) {
            append(" | aliases: ")
            append(aliases.joinToString(", "))
        }
        append(" | updated: ")
        append(Instant.ofEpochMilli(updatedAt).atZone(ZoneId.systemDefault()).toLocalDate())
    }
}
