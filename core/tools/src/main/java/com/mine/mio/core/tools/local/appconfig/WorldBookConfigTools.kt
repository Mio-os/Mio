package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.WorldBook
import com.mine.mio.core.model.WorldBookEntry
import com.mine.mio.core.model.WorldInfoPosition
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// appconfig·世界书七件：list / get / create / update(头级) / entry_upsert / entry_delete / delete。
// 写口 = WorldBookRepository.upsert/delete（与 UI 世界书页同一个函数）。
// 整书 upsert 是「头 + 明细原子重建」⇒ 条目操作一律走 getById → 改单条 → upsert（工具内 RMW）。
fun worldBookConfigTools(deps: AppConfigDeps): List<Tool> =
    listOf(
        WorldBookListTool(deps),
        WorldBookGetTool(deps),
        WorldBookCreateTool(deps),
        WorldBookUpdateTool(deps),
        WorldBookEntryUpsertTool(deps),
        WorldBookEntryDeleteTool(deps),
        WorldBookDeleteTool(deps),
    )

class WorldBookListTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "worldbook_list",
        description = "列世界书：全局共享书 + 指定助手的私有书（id / 名称 / 归属 / 条目数）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("assistant_id", buildJsonObject { put("type", "string"); put("description", "同时列出该助手的私有书；省略 = 当前会话助手") })
                },
            )
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val globals = deps.worldBooks.globalWorldBooks.first()
        val aid = arguments.strOrNull("assistant_id") ?: deps.assistantIdOf(call.sessionId)
        val privates = if (aid.isNotBlank()) deps.worldBooks.getPrivateForAssistant(aid) else emptyList()
        val lines = buildList {
            globals.forEach { add("· ${it.id}｜${it.name}｜全局｜${it.entries.size} 条") }
            privates.forEach { add("· ${it.id}｜${it.name}｜私有($aid)｜${it.entries.size} 条") }
        }
        if (lines.isEmpty()) return ToolResultContent("当前没有世界书（私有书可让助手首次进入世界书面时自动建，或用 worldbook_create 带 owner 建）。")
        return ToolResultContent("世界书 ${lines.size} 本：\n${lines.joinToString("\n")}")
    }
}

class WorldBookGetTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "worldbook_get",
        description = "读一本世界书：头 + 条目清单。默认只给条目摘要（关键词/启停/位置/正文长度）；" +
            "include_content=true 时带全部正文（书大时注意体积），给 entry_id 则只带该条正文。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("book_id", buildJsonObject { put("type", "string"); put("description", "世界书 id") })
                    put("include_content", buildJsonObject { put("type", "boolean"); put("description", "是否带全部条目正文") })
                    put("entry_id", buildJsonObject { put("type", "string"); put("description", "只带这一条正文") })
                },
            )
            put("required", buildJsonArray { add("book_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("book_id") ?: return ToolResultContent("❌ 缺少 book_id。", isError = true)
        val book = deps.worldBooks.getById(id) ?: return ToolResultContent("❌ 世界书不存在（$id）。", isError = true)
        val includeAll = arguments.boolOrNull("include_content") ?: false
        val only = arguments.strOrNull("entry_id")
        return ToolResultContent(renderBook(book, includeAll, only))
    }
}

class WorldBookCreateTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "worldbook_create",
        description = "新建世界书：不给 owner_assistant_id = 全局共享书；给了 = 该助手的私有书（一个助手只有一本，已有则报错并回现有 id）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("name", buildJsonObject { put("type", "string"); put("description", "书名") })
                    put("owner_assistant_id", buildJsonObject { put("type", "string"); put("description", "归属助手 id（省略 = 全局）") })
                },
            )
            put("required", buildJsonArray { add("name") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val name = arguments.strOrNull("name") ?: return ToolResultContent("❌ 缺少 name。", isError = true)
        val owner = arguments.strOrNull("owner_assistant_id")
        if (owner != null) {
            val existing = deps.worldBooks.getPrivateForAssistant(owner).firstOrNull()
            if (existing != null) {
                return ToolResultContent("该助手已有私有世界书 ${existing.id}（${existing.name}，${existing.entries.size} 条）；直接往里加条目。", isError = true)
            }
            if (deps.assistants.getById(owner) == null) return ToolResultContent("❌ 助手不存在（$owner）。", isError = true)
        }
        val id = UUID.randomUUID().toString()
        return runSuspendCatching { deps.worldBooks.upsert(WorldBook(id = id, name = name, ownerAssistantId = owner)) }.fold(
            onSuccess = { ToolResultContent("✅ 已创建${if (owner == null) "全局" else "私有"}世界书 $id（$name）。下一个请求起参与组装。") },
            onFailure = { ToolResultContent("❌ 创建失败：${it.message}", isError = true) },
        )
    }
}

class WorldBookUpdateTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "worldbook_update",
        description = "改世界书头（name / enabled）。条目请走 worldbook_entry_upsert。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("book_id", buildJsonObject { put("type", "string"); put("description", "世界书 id") })
                    put("name", buildJsonObject { put("type", "string"); put("description", "新名称") })
                    put("enabled", buildJsonObject { put("type", "boolean"); put("description", "整书开关") })
                },
            )
            put("required", buildJsonArray { add("book_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("book_id") ?: return ToolResultContent("❌ 缺少 book_id。", isError = true)
        val book = deps.worldBooks.getById(id) ?: return ToolResultContent("❌ 世界书不存在（$id）。", isError = true)
        val name = arguments.strOrNull("name")
        val enabled = arguments.boolOrNull("enabled")
        if (name == null && enabled == null) return ToolResultContent("❌ 没有可应用的字段（name / enabled）。", isError = true)
        val next = book.copy(name = name ?: book.name, enabled = enabled ?: book.enabled)
        return runSuspendCatching { deps.worldBooks.upsert(next) }.fold(
            onSuccess = { ToolResultContent("✅ 已写入世界书 ${next.id}（${next.name}，enabled=${next.enabled}）。下一个请求起生效。") },
            onFailure = { ToolResultContent("❌ 写入失败：${it.message}", isError = true) },
        )
    }
}

class WorldBookEntryUpsertTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "worldbook_entry_upsert",
        description = "新增或修改一个世界书条目。entry_id 存在时只修改给出的字段，省略或不存在时新建。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("book_id", buildJsonObject { put("type", "string"); put("description", "世界书 id") })
                    put("entry_id", buildJsonObject { put("type", "string"); put("description", "条目 id；给了且存在 = 修改") })
                    put("title", buildJsonObject { put("type", "string"); put("description", "条目标题") })
                    put("keys", buildJsonObject { put("type", "array"); put("description", "主关键词数组"); put("items", buildJsonObject { put("type", "string") }) })
                    put("keysecondary", buildJsonObject { put("type", "array"); put("description", "副关键词数组"); put("items", buildJsonObject { put("type", "string") }) })
                    put("content", buildJsonObject { put("type", "string"); put("description", "条目正文") })
                    put("enabled", buildJsonObject { put("type", "boolean"); put("description", "是否启用") })
                    put("constant", buildJsonObject { put("type", "boolean"); put("description", "常驻（无需关键词）") })
                    put("selective", buildJsonObject { put("type", "boolean"); put("description", "启用副关键词逻辑") })
                    put("selective_logic", buildJsonObject { put("type", "integer"); put("description", "0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL") })
                    put("position", buildJsonObject { put("type", "string"); put("description", "注入位置：BEFORE/AFTER/AN_TOP/AN_BOTTOM/AT_DEPTH/EM_TOP/EM_BOTTOM/OUTLET") })
                    put("depth", buildJsonObject { put("type", "integer"); put("description", "AT_DEPTH 的深度") })
                    put("role", buildJsonObject { put("type", "integer"); put("description", "深度注入角色：0=system，1=user，2=assistant") })
                    put("sort_order", buildJsonObject { put("type", "integer"); put("description", "排序键；新建默认取当前最大值加 1（空书为 100），修改时省略则保留") })
                    put("probability", buildJsonObject { put("type", "integer"); put("description", "触发概率 0..100") })
                    put("use_probability", buildJsonObject { put("type", "boolean"); put("description", "是否按概率触发") })
                    put("case_sensitive", buildJsonObject { put("type", "boolean"); put("description", "关键词大小写敏感") })
                    put("match_whole_words", buildJsonObject { put("type", "boolean"); put("description", "整词匹配") })
                },
            )
            put("required", buildJsonArray { add("book_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val bookId = arguments.strOrNull("book_id") ?: return ToolResultContent("❌ 缺少 book_id。", isError = true)
        val book = deps.worldBooks.getById(bookId) ?: return ToolResultContent("❌ 世界书不存在（$bookId）。", isError = true)
        val entryId = arguments.strOrNull("entry_id")
        val entries = book.entries.toMutableList()
        val idx = entryId?.let { id -> entries.indexOfFirst { it.entryId == id } } ?: -1
        val old = if (idx >= 0) entries[idx] else WorldBookEntry(
            entryId = entryId ?: UUID.randomUUID().toString(),
            sortOrder = (entries.maxOfOrNull { it.sortOrder } ?: 99) + 1,
        )
        val position = arguments.strOrNull("position")?.let { raw ->
            WorldInfoPosition.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: return ToolResultContent("❌ position 非法：$raw（BEFORE/AFTER/AN_TOP/AN_BOTTOM/AT_DEPTH/EM_TOP/EM_BOTTOM/OUTLET）。", isError = true)
        }
        val updated = old.copy(
            title = arguments.strOrNull("title") ?: old.title,
            keys = arguments.listOrNull("keys") ?: old.keys,
            keysecondary = arguments.listOrNull("keysecondary") ?: old.keysecondary,
            content = arguments.strOrNull("content") ?: old.content,
            enabled = arguments.boolOrNull("enabled") ?: old.enabled,
            constant = arguments.boolOrNull("constant") ?: old.constant,
            selective = arguments.boolOrNull("selective") ?: old.selective,
            selectiveLogic = arguments.intOrNull("selective_logic") ?: old.selectiveLogic,
            position = position ?: old.position,
            depth = arguments.intOrNull("depth") ?: old.depth,
            role = arguments.intOrNull("role") ?: old.role,
            sortOrder = arguments.intOrNull("sort_order") ?: old.sortOrder,
            probability = (arguments.intOrNull("probability") ?: old.probability).coerceIn(0, 100),
            useProbability = arguments.boolOrNull("use_probability") ?: old.useProbability,
            caseSensitive = arguments.boolOrNull("case_sensitive") ?: old.caseSensitive,
            matchWholeWords = arguments.boolOrNull("match_whole_words") ?: old.matchWholeWords,
        )
        if (idx >= 0) entries[idx] = updated else entries += updated
        return runSuspendCatching { deps.worldBooks.upsert(book.copy(entries = entries)) }.fold(
            onSuccess = { ToolResultContent("✅ 已${if (idx >= 0) "更新" else "新增"}条目 ${updated.entryId}（${updated.title.ifBlank { "无题" }}）；书 ${bookId} 现 ${entries.size} 条。下一个请求起生效。") },
            onFailure = { ToolResultContent("❌ 写入失败：${it.message}", isError = true) },
        )
    }
}

class WorldBookEntryDeleteTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "worldbook_entry_delete",
        description = "删除世界书里的一个条目。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("book_id", buildJsonObject { put("type", "string"); put("description", "世界书 id") })
                    put("entry_id", buildJsonObject { put("type", "string"); put("description", "条目 id") })
                },
            )
            put("required", buildJsonArray { add("book_id"); add("entry_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val bookId = arguments.strOrNull("book_id") ?: return ToolResultContent("❌ 缺少 book_id。", isError = true)
        val entryId = arguments.strOrNull("entry_id") ?: return ToolResultContent("❌ 缺少 entry_id。", isError = true)
        val book = deps.worldBooks.getById(bookId) ?: return ToolResultContent("❌ 世界书不存在（$bookId）。", isError = true)
        val rest = book.entries.filterNot { it.entryId == entryId }
        if (rest.size == book.entries.size) return ToolResultContent("❌ 条目不存在（$entryId）。", isError = true)
        return runSuspendCatching { deps.worldBooks.upsert(book.copy(entries = rest)) }.fold(
            onSuccess = { ToolResultContent("✅ 已删除条目 $entryId；书 $bookId 现 ${rest.size} 条。下一个请求起生效。") },
            onFailure = { ToolResultContent("❌ 写入失败：${it.message}", isError = true) },
        )
    }
}

class WorldBookDeleteTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "worldbook_delete",
        description = "删除一本全局世界书（助手私有书不可单独删，会被后端拒绝）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject { put("book_id", buildJsonObject { put("type", "string"); put("description", "世界书 id") }) },
            )
            put("required", buildJsonArray { add("book_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("book_id") ?: return ToolResultContent("❌ 缺少 book_id。", isError = true)
        return runSuspendCatching { deps.worldBooks.delete(id) }.fold(
            onSuccess = { ToolResultContent("✅ 已删除世界书 $id（引用它的助手会自动解绑该引用）。") },
            onFailure = { ToolResultContent("❌ 无法删除：${it.message}", isError = true) },
        )
    }
}
