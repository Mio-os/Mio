package com.mine.mio.core.memory.tool

import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.tool.MEMORY_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryScopeType
import com.mine.mio.core.model.MemoryWriteResult
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 记忆写入三件工具：memory_write 新建/整文覆写；memory_edit 精确替换；memory_delete 整文件删。
// 乐观锁冲突回传最新内容供模型同轮合并重试；全失败态可读文本绝不抛。
// 语境从调用身份解析（见 CallMemoryContextResolver），不吃全局选中。
class MemoryWriteTool internal constructor(
    private val sessions: com.mine.mio.core.domain.repository.SessionRepository,
    private val memoryRepo: MemoryRepository,
    private val owner: MemoryContextResolver? = null,
) : Tool {

    override val definition = ToolDefinition(
        name = "memory_write",
        description = "新建或整体覆写一份长期记忆文件（用于用户明确要求保存或已启动的整理任务；局部修改请用 memory_edit）。" +
            "name 用简洁主题词，同一主题合并进已有文件别另起新名；scope / category / if_version 见参数说明。",
        inputSchema = writeSchema(
            extra = {
                put("content", buildJsonObject {
                    put("type", "string")
                    put("description", "完整新内容（markdown；开头 frontmatter：name/description/aliases）")
                })
                putScopeSchema()
                putCategorySchema()
                put("if_version", ifVersionSchema())
            },
            required = { add("name"); add("content") },
        ),
        source = ToolSource.LOCAL,
        group = MEMORY_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val name = arguments.argString("name")
        val content = arguments.argString("content")
        if (name.isBlank() || content.isBlank()) {
            return@withContext ToolResultContent("❌ 缺少参数 name 或 content。", isError = true)
        }
        val ifVersion = arguments.argString("if_version").ifBlank { null }
        val target = (owner ?: CallMemoryContextResolver(sessions, call)).resolveTarget(arguments.argString("scope"), arguments.argString("category"))
        if (target.error != null) return@withContext ToolResultContent(target.error!!, isError = true)
        toolResultOf(name, memoryRepo.writeFile(target.scope!!, target.category!!, name, content, ifVersion))
    }
}

class MemoryEditTool internal constructor(
    private val sessions: com.mine.mio.core.domain.repository.SessionRepository,
    private val memoryRepo: MemoryRepository,
    private val owner: MemoryContextResolver? = null,
) : Tool {

    override val definition = ToolDefinition(
        name = "memory_edit",
        description = "在记忆文件里做一处精确替换（old_str 必须在文件中唯一）。new_str 留空时删除匹配片段。" +
            "scope = 级（缺省 \"workspace\" 当前工作区）；category = 栏（缺省 \"comprehensive\" 综合）。" +
            "if_version 传最近一次读到的 version。",
        inputSchema = writeSchema(
            extra = {
                put("old_str", buildJsonObject {
                    put("type", "string")
                    put("description", "要替换的原文（须唯一）")
                })
                put("new_str", buildJsonObject {
                    put("type", "string")
                    put("description", "替换后的文本；留空时删除 old_str 匹配的片段")
                })
                putScopeSchema()
                putCategorySchema()
                put("if_version", ifVersionSchema())
            },
            required = { add("name"); add("old_str") },
        ),
        source = ToolSource.LOCAL,
        group = MEMORY_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.WRITE,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val name = arguments.argString("name")
        val oldStr = arguments.argString("old_str")
        if (name.isBlank() || oldStr.isBlank()) {
            return@withContext ToolResultContent("❌ 缺少参数 name 或 old_str。", isError = true)
        }
        val newStr = arguments.argString("new_str")
        val ifVersion = arguments.argString("if_version").ifBlank { null }
        val target = (owner ?: CallMemoryContextResolver(sessions, call)).resolveTarget(arguments.argString("scope"), arguments.argString("category"))
        if (target.error != null) return@withContext ToolResultContent(target.error!!, isError = true)
        toolResultOf(name, memoryRepo.replaceInFile(target.scope!!, target.category!!, name, oldStr, newStr, ifVersion))
    }
}

class MemoryDeleteTool internal constructor(
    private val sessions: com.mine.mio.core.domain.repository.SessionRepository,
    private val memoryRepo: MemoryRepository,
    private val owner: MemoryContextResolver? = null,
) : Tool {

    override val definition = ToolDefinition(
        name = "memory_delete",
        description = "删除一份记忆文件。用户明确要求遗忘时设置 forget=true，整理中的移动或去重不设置。" +
            "scope = 级（缺省 \"workspace\" 当前工作区）；category = 栏（缺省 \"comprehensive\" 综合）。" +
            "if_version 传最近一次读到的 version。",
        inputSchema = writeSchema(
            extra = {
                putScopeSchema()
                putCategorySchema()
                put("if_version", ifVersionSchema())
            },
            required = { add("name") },
        ),
        source = ToolSource.LOCAL,
        group = MEMORY_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val name = arguments.argString("name")
        if (name.isBlank()) return@withContext ToolResultContent("❌ 缺少参数 name。", isError = true)
        val ifVersion = arguments.argString("if_version").ifBlank { null }
        val target = (owner ?: CallMemoryContextResolver(sessions, call)).resolveTarget(arguments.argString("scope"), arguments.argString("category"))
        if (target.error != null) return@withContext ToolResultContent(target.error!!, isError = true)
        toolResultOf(name, memoryRepo.deleteFile(target.scope!!, target.category!!, name, ifVersion))
    }
}

// scope 参数 → 级（缺省 workspace；具体 id 由调用方结合 resolver 填）。
internal fun fileScopeOf(scopeRaw: String): MemoryScope = when (scopeRaw.trim().lowercase()) {
    "global" -> MemoryScope.global()
    "session" -> MemoryScope(MemoryScopeType.SESSION, "")
    else -> MemoryScope(MemoryScopeType.WORKSPACE, "")
}

// category 参数 → 栏（缺省综合）。
internal fun categoryOf(categoryRaw: String): MemoryCategory =
    if (categoryRaw.trim().lowercase() == "profile") MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE

// 四元组定位结果（scope/category 或可读错误）。
internal data class MemoryTarget(val scope: MemoryScope?, val category: MemoryCategory?, val error: String?)

// scope + category + resolver → 具体级与栏（workspace/session 需语境 id；缺语境 = 可读错误）。
internal suspend fun MemoryContextResolver.resolveTarget(scopeRaw: String, categoryRaw: String): MemoryTarget {
    val category = categoryOf(categoryRaw)
    val scope = fileScopeOf(scopeRaw)
    return when (scope.type) {
        MemoryScopeType.WORKSPACE -> {
            val workspaceId = workspaceId()
                ?: return MemoryTarget(scope, category, "❌ 当前会话未绑定工作区，无法操作工作区记忆；如要操作全局请传 scope=\"global\"，或操作会话传 scope=\"session\"。")
            MemoryTarget(MemoryScope.workspace(workspaceId), category, null)
        }
        MemoryScopeType.SESSION -> {
            val sessionId = sessionId()
                ?: return MemoryTarget(scope, category, "❌ 当前没有会话语境，无法操作会话记忆。")
            MemoryTarget(MemoryScope.session(sessionId), category, null)
        }
        MemoryScopeType.GLOBAL -> MemoryTarget(MemoryScope.global(), category, null)
    }
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putScopeSchema() = put("scope", buildJsonObject {
    put("type", "string")
    put("enum", buildJsonArray { add("workspace"); add("session"); add("global") })
    put("description", "级：workspace = 当前工作区（项目）记忆（缺省）/ session = 所属主会话记忆 / global = 用户全局记忆")
})

private fun kotlinx.serialization.json.JsonObjectBuilder.putCategorySchema() = put("category", buildJsonObject {
    put("type", "string")
    put("enum", buildJsonArray { add("comprehensive"); add("profile") })
    put("description", "栏：comprehensive = 综合记忆（缺省，什么都可记）/ profile = 用户画像（只记用户本人的事实）")
})

private fun ifVersionSchema() = buildJsonObject {
    put("type", "string")
    put("description", "最近读到的版本号，新建传 \"new\"")
}

private fun writeSchema(
    extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
    required: kotlinx.serialization.json.JsonArrayBuilder.() -> Unit,
): JsonObject = buildJsonObject {
    put("type", "object")
    put(
        "properties",
        buildJsonObject {
            put("name", buildJsonObject {
                put("type", "string")
                put("description", "文件名（简洁主题词，中文优先；同主题合并进已有文件，别另起新名）")
            })
            put("source", buildJsonObject {
                put("type", "string")
                put("description", "整理时填写证据清单里的消息编号，整理已有文件时填写 memory_read 返回的来源文件 source 标识。")
            })
            put("forget", buildJsonObject {
                put("type", "boolean")
                put("description", "用户明确要求遗忘该条时传 true；移动或普通去重无需设置。")
            })
            extra()
        },
    )
    put("required", buildJsonArray(required))
}

internal fun JsonObject.argString(key: String): String =
    runCatching { this[key]?.jsonPrimitive?.contentOrNull.orEmpty() }.getOrDefault("")

// 三态 → 可读文本；Conflict 附最新内容与版本（模型可同轮合并重试）。
internal fun toolResultOf(name: String, result: MemoryWriteResult): ToolResultContent = when (result) {
    is MemoryWriteResult.Success -> {
        val file = result.file
        if (file == null) ToolResultContent("已删除 $name。")
        else ToolResultContent("已写入 $name（version=${file.version}）。")
    }

    is MemoryWriteResult.Conflict -> {
        val current = result.current
        val builder = StringBuilder("❌ 版本冲突：")
        if (current == null) {
            builder.append("$name 不存在。请先用 memory_write 新建（if_version=\"new\"）。")
        } else {
            builder.append("$name 已被修改。请把你的改动合并进最新内容后重试。")
            builder.append("\ncurrent_version: ").append(current.version)
            builder.append("\ncurrent_content:\n").append(current.content)
        }
        ToolResultContent(builder.toString(), isError = true)
    }

    is MemoryWriteResult.Rejected -> ToolResultContent("❌ ${result.reason}", isError = true)
}
