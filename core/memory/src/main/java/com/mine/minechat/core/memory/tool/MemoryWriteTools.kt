package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.MemoryWriteResult
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 记忆写入三件（方案 D3）：
 * [MemoryWriteTool] 新建/整卡覆写（"scene" = 现场状态卡，锚当前链尾）；
 * [MemoryEditTool] 精确替换（old_str 须唯一，空 new_str = 删行）；
 * [MemoryDeleteTool] 整文件删（仅用户明确要求遗忘时）。
 * 乐观锁冲突回传最新内容供模型同轮合并重试（方案 D4）；全失败态可读文本绝不抛。
 */
class MemoryWriteTool internal constructor(
    private val resolver: SceneResolver,
    private val memoryRepo: MemoryRepository,
) : Tool {

    constructor(
        selection: ChatSelection,
        messageRepo: MessageRepository,
        memoryRepo: MemoryRepository,
    ) : this(SelectionSceneResolver(selection, messageRepo), memoryRepo)

    override val definition = ToolDefinition(
        name = "memory_write",
        description = "新建或整体覆盖一份记忆。path = \"scene\" 覆写当前会话的现场状态卡（用最新内容整卡重写）。" +
            "path = \"/characters/背景.md\" 等路径写记忆文件：scope 缺省（\"assistant\"）= 当前角色自己的记忆〔关于本角色/剧情/设定的信息〕，" +
            "\"session\" = 本会话域〔随本会话存亡的临时记忆，如本局约定/临时设定〕，" +
            "\"global\" = 用户全局记忆〔关于用户本人的长期事实〕。if_version 传最近一次读到的 version（新建传 \"new\"）。仅在用户明确要求记住某事时使用。",
        inputSchema = writeSchema(
            extra = {
                put("content", buildJsonObject {
                    put("type", "string")
                    put("description", "完整新内容（markdown；文件含 frontmatter）")
                })
                put(
                    "scope",
                    buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray { add("assistant"); add("session"); add("global") })
                        put("description", "目标域：assistant = 当前角色的记忆（缺省）/ session = 当前会话域（随本会话存亡）/ global = 用户全局记忆")
                    },
                )
                put("if_version", ifVersionSchema())
            },
            required = { add("path"); add("content") },
        ),
        source = ToolSource.LOCAL,
        group = MEMORY_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = withContext(Dispatchers.IO) {
        val path = arguments.argString("path")
        val content = arguments.argString("content")
        if (path.isBlank() || content.isBlank()) {
            return@withContext ToolResultContent("❌ 缺少参数 path 或 content。", isError = true)
        }
        val ifVersion = arguments.argString("if_version").ifBlank { null }

        if (path.trim() == SCENE_PSEUDO_PATH) {
            val session = resolver.sessionId()
                ?: return@withContext ToolResultContent("❌ 本任务不涉及会话现场卡。", isError = true)
            val anchor = resolver.anchorOf(session)
                ?: return@withContext ToolResultContent("❌ 当前会话还没有消息，状态卡无处锚定。", isError = true)
            runCatching { memoryRepo.writeSceneCard(session, anchor, content) }
                .fold(
                    { ToolResultContent("已覆写现场状态卡（锚 $anchor）。") },
                    { ToolResultContent("❌ 写状态卡失败：${it.message ?: "未知错误"}", isError = true) },
                )
        } else {
            val (scope, scopeError) = resolver.resolveFileScope(arguments.argString("scope"))
            if (scopeError != null) return@withContext ToolResultContent(scopeError, isError = true)
            toolResultOf(path, memoryRepo.writeFile(scope, path, content, ifVersion))
        }
    }
}

class MemoryEditTool internal constructor(
    private val resolver: SceneResolver,
    private val memoryRepo: MemoryRepository,
) : Tool {

    override val definition = ToolDefinition(
        name = "memory_edit",
        description = "在记忆文件里做一处精确替换（old_str 必须在文件中唯一）。new_str 留空 = 删除那一行。" +
            "scope 缺省（\"assistant\"）= 当前角色自己的记忆，\"session\" = 本会话域，\"global\" = 用户全局记忆。if_version 传最近一次读到的 version。现场状态卡请用 memory_write 整卡重写。",
        inputSchema = writeSchema(
            extra = {
                put("old_str", buildJsonObject {
                    put("type", "string")
                    put("description", "要替换的原文（须唯一）")
                })
                put("new_str", buildJsonObject {
                    put("type", "string")
                    put("description", "替换后的文本；留空 = 删除该行")
                })
                put(
                    "scope",
                    buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray { add("assistant"); add("session"); add("global") })
                        put("description", "目标域：assistant = 当前角色的记忆（缺省）/ session = 当前会话域（随本会话存亡）/ global = 用户全局记忆")
                    },
                )
                put("if_version", ifVersionSchema())
            },
            required = { add("path"); add("old_str") },
        ),
        source = ToolSource.LOCAL,
        group = MEMORY_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = withContext(Dispatchers.IO) {
        val path = arguments.argString("path")
        val oldStr = arguments.argString("old_str")
        if (path.isBlank() || oldStr.isBlank()) {
            return@withContext ToolResultContent("❌ 缺少参数 path 或 old_str。", isError = true)
        }
        val newStr = arguments.argString("new_str")
        val ifVersion = arguments.argString("if_version").ifBlank { null }
        val (scope, scopeError) = resolver.resolveFileScope(arguments.argString("scope"))
        if (scopeError != null) return@withContext ToolResultContent(scopeError, isError = true)
        toolResultOf(path, memoryRepo.replaceInFile(scope, path, oldStr, newStr, ifVersion))
    }
}

class MemoryDeleteTool internal constructor(
    private val resolver: SceneResolver,
    private val memoryRepo: MemoryRepository,
) : Tool {

    override val definition = ToolDefinition(
        name = "memory_delete",
        description = "删除一份记忆文件（仅在用户明确要求彻底遗忘某主题时使用）。" +
            "scope 缺省（\"assistant\"）= 当前角色自己的记忆，\"session\" = 本会话域，\"global\" = 用户全局记忆。if_version 传最近一次读到的 version。",
        inputSchema = writeSchema(
            extra = {
                put(
                    "scope",
                    buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray { add("assistant"); add("session"); add("global") })
                        put("description", "目标域：assistant = 当前角色的记忆（缺省）/ session = 当前会话域（随本会话存亡）/ global = 用户全局记忆")
                    },
                )
                put("if_version", ifVersionSchema())
            },
            required = { add("path") },
        ),
        source = ToolSource.LOCAL,
        group = MEMORY_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = withContext(Dispatchers.IO) {
        val path = arguments.argString("path")
        if (path.isBlank()) return@withContext ToolResultContent("❌ 缺少参数 path。", isError = true)
        val ifVersion = arguments.argString("if_version").ifBlank { null }
        val (scope, scopeError) = resolver.resolveFileScope(arguments.argString("scope"))
        if (scopeError != null) return@withContext ToolResultContent(scopeError, isError = true)
        toolResultOf(path, memoryRepo.deleteFile(scope, path, ifVersion))
    }
}

// ---- 私有小件 ----

/** scope 参数 → 域（M2-2 缺省 assistant；M3 后演进加 session 三值；具体 id 由调用方结合 resolver 填）。 */
internal fun fileScopeOf(scopeRaw: String): MemoryScope = when (scopeRaw.trim().lowercase()) {
    "global" -> MemoryScope.global()
    "session" -> MemoryScope(MemoryScopeType.SESSION, "")
    else -> MemoryScope(MemoryScopeType.ASSISTANT, "")
}

/** scope 域 + resolver → 具体域（assistant/session 需语境 id；缺语境 = 可读错误）。 */
internal suspend fun SceneResolver.resolveFileScope(scopeRaw: String): Pair<MemoryScope, String?> {
    val scope = fileScopeOf(scopeRaw)
    if (scope.type == MemoryScopeType.ASSISTANT) {
        val assistantId = assistantId()
            ?: return scope to "❌ 当前没有选中助手，无法操作角色记忆；如要操作全局请传 scope=\"global\"。"
        return MemoryScope.assistant(assistantId) to null
    }
    if (scope.type == MemoryScopeType.SESSION) {
        val sessionId = sessionId()
            ?: return scope to "❌ 当前没有会话语境，无法操作会话记忆。"
        return MemoryScope.session(sessionId) to null
    }
    return scope to null
}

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
            put("path", buildJsonObject {
                put("type", "string")
                put("description", "目标路径：\"scene\" 或以 .md 结尾的绝对路径")
            })
            extra()
        },
    )
    put("required", buildJsonArray(required))
}

internal fun JsonObject.argString(key: String): String =
    runCatching { this[key]?.jsonPrimitive?.contentOrNull.orEmpty() }.getOrDefault("")

/** 三态 → 可读文本；Conflict 附最新内容与版本（模型可同轮合并重试，方案 D4）。 */
internal fun toolResultOf(path: String, result: MemoryWriteResult): ToolResultContent = when (result) {
    is MemoryWriteResult.Success -> {
        val file = result.file
        if (file == null) ToolResultContent("已删除 $path。")
        else ToolResultContent("已写入 ${file.path}（version=${file.version}）。")
    }

    is MemoryWriteResult.Conflict -> {
        val current = result.current
        val builder = StringBuilder("❌ 版本冲突：")
        if (current == null) {
            builder.append("$path 不存在。请先用 memory_write 新建（if_version=\"new\"）。")
        } else {
            builder.append("$path 已被修改。请把你的改动合并进最新内容后重试。")
            builder.append("\ncurrent_version: ").append(current.version)
            builder.append("\ncurrent_content:\n").append(current.content)
        }
        ToolResultContent(builder.toString(), isError = true)
    }

    is MemoryWriteResult.Rejected -> ToolResultContent("❌ ${result.reason}", isError = true)
}
