package com.mine.mio.core.memory.tool

import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.tool.MEMORY_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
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

private const val MAX_READ_NAMES = 20

// memory_read（零隐式注入：记忆只经显式工具通道）。缺省读三域清单；带 names 读文件全文（附 version）；
// 全失败态可读文本绝不抛。语境从调用身份解析（见 CallMemoryContextResolver），不吃全局选中。
class MemoryReadTool internal constructor(
    private val sessions: com.mine.mio.core.domain.repository.SessionRepository,
    private val memoryRepo: MemoryRepository,
    private val owner: MemoryContextResolver? = null,
) : Tool {

    override val definition = ToolDefinition(
        name = "memory_read",
        description = "读取记忆。不带参数时返回三段清单：所属主会话的共享记忆、当前角色自己的记忆、全局记忆" +
            "（每段按「用户画像 / 综合记忆」两栏分组）。带 names 时读取具体文件全文" +
            "（scope = 级缺省读当前角色，category = 栏缺省综合）。" +
            "分工：关于用户本人的长期事实在全局；关于本角色/剧情/设定的在当前角色名下；只在本局有效的在会话域。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "names",
                        buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject { put("type", "string") })
                            put("maxItems", MAX_READ_NAMES)
                            put("description", "要读取的文件名列表；缺省返回三段清单")
                        },
                    )
                    put(
                        "scope",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("assistant"); add("session"); add("global") })
                            put("description", "级：assistant = 当前角色的记忆（缺省）/ session = 所属主会话的共享记忆 / global = 用户全局记忆")
                        },
                    )
                    put(
                        "category",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("comprehensive"); add("profile") })
                            put("description", "栏：comprehensive = 综合记忆（缺省）/ profile = 用户画像")
                        },
                    )
                },
            )
        },
        source = ToolSource.LOCAL,
        group = MEMORY_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val resolver = owner ?: CallMemoryContextResolver(sessions, call)
        val names = parseNames(arguments)
        if (names == null) defaultRead(resolver) else readNames(resolver, names, arguments.argString("scope"), arguments.argString("category"))
    }

    // 缺省读：三域清单（每域按栏分组）。
    private suspend fun defaultRead(resolver: MemoryContextResolver): ToolResultContent {
        val builder = StringBuilder()
        val session = resolver.sessionId()
        if (session != null) {
            builder.append("<memory_session_listing>\n")
            appendListing(builder, memoryRepo.getFiles(MemoryScope.session(session)))
            builder.append("</memory_session_listing>\n\n")
        }
        val assistantId = resolver.assistantId()
        if (assistantId != null) {
            builder.append("<memory_assistant_listing>\n")
            appendListing(builder, memoryRepo.getFiles(MemoryScope.assistant(assistantId)))
            builder.append("</memory_assistant_listing>\n\n")
        }
        builder.append("<memory_listing>\n")
        appendListing(builder, memoryRepo.getFiles(MemoryScope.global()))
        builder.append("</memory_listing>")
        return ToolResultContent(builder.toString())
    }

    private fun appendListing(builder: StringBuilder, files: List<MemoryFile>) {
        if (files.isEmpty()) {
            builder.append("(no files yet)\n")
            return
        }
        for (category in listOf(MemoryCategory.PROFILE, MemoryCategory.COMPREHENSIVE)) {
            val ofCategory = files.filter { it.category == category }
            if (ofCategory.isEmpty()) continue
            builder.append("[${categoryLabel(category)}]\n")
            ofCategory.forEach { builder.appendLine(it.toListingLine()) }
        }
    }

    private fun categoryLabel(category: MemoryCategory): String =
        if (category == MemoryCategory.PROFILE) "用户画像" else "综合记忆"

    private suspend fun readNames(resolver: MemoryContextResolver, names: List<String>, scopeRaw: String, categoryRaw: String): ToolResultContent {
        val target = resolver.resolveTarget(scopeRaw, categoryRaw)
        if (target.error != null) return ToolResultContent(target.error!!, isError = true)
        val builder = StringBuilder()
        val notFound = mutableListOf<String>()
        for (raw in names) {
            val file = memoryRepo.getFile(target.scope!!, target.category!!, raw)
            if (file == null) {
                notFound += raw
            } else {
                val source = "${target.scope.type}/${target.scope.id}/${file.category}/${file.name}@${file.version}"
                builder.append("<memory_file source=\"$source\" name=\"${file.name}\" version=\"${file.version}\">\n")
                builder.append(file.content.trim())
                builder.append("\n</memory_file>\n\n")
            }
        }
        if (notFound.isNotEmpty()) builder.append("not_found: ${notFound.joinToString(", ")}")
        return ToolResultContent(builder.toString().trim())
    }

    private fun parseNames(arguments: JsonObject): List<String>? {
        val value = arguments["names"] ?: return null
        // 有些模型只读一个文件时会直接传字符串
        return when (value) {
            is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> listOfNotNull(value.contentOrNull)
            else -> emptyList()
        }.take(MAX_READ_NAMES).ifEmpty { null }
    }

    private fun MemoryFile.toListingLine(): String = buildString {
        append(name)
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
