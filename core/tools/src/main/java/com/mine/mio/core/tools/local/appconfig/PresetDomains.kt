package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.BUILTIN_PRESET_IDS
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ToolResultContent
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

private val PRESET_META_KEYS = setOf("domain", "id", "parent_id", "fields", "from_copy", "preset_id")

/** 预设头配置域：列表 / 详情（支持按 detail=entry_identifier 读单条正文）/ 新建（支持 from_copy）/ 改 / 删。 */
internal class PresetDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "preset"
    override val label = "预设"
    override val summary = "管理提示词预设头（名称、合并相邻 system 消息开关）及查看条目索引；改单条正文请用 preset_entry。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "预设名称", requiredOnCreate = true, effect = "下一请求"),
        FieldSpec("squash_system_messages", "boolean", "是否合并相邻 system 消息", effect = "下一请求"),
    )
    override val notes = listOf(
        "内置预设可改内容、不可删除。",
        "config_get(domain=\"preset\", id=\"...\", detail=\"entry_identifier\") 可同时读取该条目的完整正文。",
        "create 支持 from_copy 传源预设 id 复制全部条目；省略时按默认结构创建。",
    )

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: args.strOrNull("preset_id")
        if (id != null) {
            val preset = deps.presets.getById(id) ?: return errResult("预设不存在（$id）。")
            return okResult(renderPreset(preset, args.strOrNull("detail")))
        }
        val all = deps.presets.presets.first()
        if (all.isEmpty()) return okResult("当前没有预设（内置预设应由启动播种补齐）。")
        val lines = all.map { p ->
            "· ${p.id}｜${p.name}｜${p.entries.size} 条" + if (p.id in BUILTIN_PRESET_IDS) "｜内置(不可删)" else ""
        }
        return okResult("预设 ${all.size} 个：\n${lines.joinToString("\n")}")
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(PRESET_META_KEYS)
        val name = payload.strOrNull("name") ?: return errResult("缺少 name（预设名必填）。")
        val copyFrom = args.strOrNull("from_copy") ?: payload.strOrNull("copy_from")
        val newId = UUID.randomUUID().toString()
        val created = if (copyFrom != null) {
            val src = deps.presets.getById(copyFrom) ?: return errResult("源预设不存在（$copyFrom）。")
            src.copy(id = newId, name = name)
        } else {
            DefaultPresetFactory.create().copy(id = newId, name = name)
        }
        val squash = payload.boolOrNull("squash_system_messages")
        val finalPreset = if (squash != null) created.copy(squashSystemMessages = squash) else created
        return runSuspendCatching { deps.presets.upsert(finalPreset) }.fold(
            onSuccess = { okResult("✅ 已创建预设 $newId（$name，${finalPreset.entries.size} 条）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: args.strOrNull("preset_id") ?: return errResult("缺少预设 id。")
        val preset = deps.presets.getById(id) ?: return errResult("预设不存在（$id）。")
        val payload = args.fieldsPayload(PRESET_META_KEYS)
        val name = payload.strOrNull("name")
        val squash = payload.boolOrNull("squash_system_messages")
        val unknown = payload.keys.filterNot { it == "name" || it == "squash_system_messages" }
        if (name == null && squash == null) {
            val hint = if (unknown.isEmpty()) "没有可应用的字段。" else "未知字段：${unknown.joinToString(", ")}。合法字段：name, squash_system_messages"
            return errResult(hint)
        }
        val next = preset.copy(
            name = name ?: preset.name,
            squashSystemMessages = squash ?: preset.squashSystemMessages,
        )
        val touched = listOfNotNull("name".takeIf { name != null }, "squash_system_messages".takeIf { squash != null }).joinToString(", ")
        return runSuspendCatching { deps.presets.upsert(next) }.fold(
            onSuccess = {
                val warn = if (unknown.isEmpty()) "" else "\n⚠ 以下键不认识、已忽略：${unknown.joinToString(", ")}"
                okResult("✅ 已写入预设 ${next.id}（${next.name}）：$touched。下一个请求起生效。$warn")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: args.strOrNull("preset_id") ?: return errResult("缺少预设 id。")
        return runSuspendCatching { deps.presets.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除预设 $id（绑定它的助手会回落到内置默认）。") },
            onFailure = { errResult("无法删除：${it.message}") },
        )
    }
}

/** 预设条目子域（parent_id = preset_id，id = entry identifier）。 */
internal class PresetEntryDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "preset_entry"
    override val label = "预设条目"
    override val summary = "按单条读写、追加、修改、启停、移动或删除预设内的提示词条目，避免整包覆盖。"
    override val parentLabel = "preset_id（必填）"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "条目名", effect = "下一请求"),
        FieldSpec("content", "string", "条目正文（可含宏）", effect = "下一请求"),
        FieldSpec("role", "string", "消息角色", enumValues = listOf("system", "user", "assistant"), effect = "下一请求"),
        FieldSpec("enabled", "boolean", "是否启用（新建默认 false）", effect = "下一请求"),
        FieldSpec("mounted", "boolean", "是否挂载参与提示词组装（仅 patch 可改，新建固定 true）", effect = "下一请求"),
        FieldSpec("injection_position", "integer|null", "深度注入位置（null 清除深度注入）", effect = "下一请求"),
        FieldSpec("injection_depth", "integer|null", "深度（null 清除）", effect = "下一请求"),
        FieldSpec("injection_order", "integer|null", "同深度排序（null 清除）", effect = "下一请求"),
        FieldSpec("to_index", "integer", "仅 patch：移动到目标下标（从 0 开始，按完整条目表计数；挂载条目最终排在未挂载前）", effect = "下一请求"),
    )
    override val notes = listOf(
        "结构性占位槽（marker=true）只允许 patch 修改 enabled（启停）或 to_index（移动），禁止修改正文或删除。",
        "patch 传字段 toggle=true 可直接反转当前 enabled 状态。",
    )

    private val allowedPatchKeys = fields.map { it.name }.toSet() + "toggle"

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val presetId = args.strOrNull("parent_id") ?: args.strOrNull("preset_id")
            ?: return errResult("缺少 parent_id（预设 id）。")
        val preset = deps.presets.getById(presetId) ?: return errResult("预设不存在（$presetId）。")
        val entryId = args.strOrNull("id") ?: args.strOrNull("identifier")
        return okResult(renderPreset(preset, entryId))
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val presetId = args.strOrNull("parent_id") ?: args.strOrNull("preset_id")
            ?: return errResult("缺少 parent_id（预设 id）。")
        val preset = deps.presets.getById(presetId) ?: return errResult("预设不存在（$presetId）。")
        val payload = args.fieldsPayload(PRESET_META_KEYS)
        val role = payload.strOrNull("role") ?: "system"
        if (role !in VALID_ROLES) return errResult("role 非法：$role（合法值：system|user|assistant）。")
        val entries = preset.entries.toMutableList()
        val entry = PresetEntry(
            entryIndex = entries.size,
            identifier = UUID.randomUUID().toString(),
            name = payload.strOrNull("name") ?: "新建条目",
            role = role,
            content = payload.rawStrOrNull("content").orEmpty(),
            enabled = payload.boolOrNull("enabled") ?: false,
            mounted = true,
            injectionPosition = payload.intOrNull("injection_position"),
            injectionDepth = payload.intOrNull("injection_depth"),
            injectionOrder = payload.intOrNull("injection_order"),
        )
        entries += entry
        return save(preset, normalize(entries), "已追加条目 ${entry.identifier}")
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val presetId = args.strOrNull("parent_id") ?: args.strOrNull("preset_id")
            ?: return errResult("缺少 parent_id（预设 id）。")
        val entryId = args.strOrNull("id") ?: args.strOrNull("identifier")
            ?: return errResult("缺少条目 id（identifier）。")
        val preset = deps.presets.getById(presetId) ?: return errResult("预设不存在（$presetId）。")
        val entries = preset.entries.toMutableList()
        val idx = entries.indexOfFirst { it.identifier == entryId }
        if (idx < 0) return errResult("条目不存在（identifier=$entryId）。")
        val old = entries[idx]
        val payload = args.fieldsPayload(PRESET_META_KEYS + "identifier")
        val unknown = payload.keys.filterNot { it in allowedPatchKeys }
        if (payload.isEmpty() || payload.keys.all { it in unknown }) {
            return errResult("没有可应用的字段。合法字段：${allowedPatchKeys.joinToString(", ")}")
        }
        val contentEditKeys = payload.keys - setOf("enabled", "toggle", "to_index") - unknown.toSet()
        if (old.marker && contentEditKeys.isNotEmpty()) {
            return errResult("结构性槽位「${old.name}」只允许启停（enabled/toggle）或移动（to_index），不允许修改：${contentEditKeys.joinToString(", ")}。")
        }
        val newRole = payload.strOrNull("role")
        if (newRole != null && newRole !in VALID_ROLES) {
            return errResult("role 非法：$newRole（合法值：system|user|assistant）。")
        }
        val nextEnabled = when {
            payload.boolOrNull("enabled") != null -> payload.boolOrNull("enabled")!!
            payload.boolOrNull("toggle") == true -> !old.enabled
            else -> old.enabled
        }
        val updated = old.copy(
            name = payload.strOrNull("name") ?: old.name,
            content = payload.rawStrOrNull("content") ?: old.content,
            role = newRole ?: old.role,
            enabled = nextEnabled,
            mounted = payload.boolOrNull("mounted") ?: old.mounted,
            injectionPosition = if (payload.isExplicitNull("injection_position")) null else payload.intOrNull("injection_position") ?: old.injectionPosition,
            injectionDepth = if (payload.isExplicitNull("injection_depth")) null else payload.intOrNull("injection_depth") ?: old.injectionDepth,
            injectionOrder = if (payload.isExplicitNull("injection_order")) null else payload.intOrNull("injection_order") ?: old.injectionOrder,
        )
        entries[idx] = updated
        val toIndex = payload.intOrNull("to_index")
        if (toIndex != null) {
            if (toIndex !in entries.indices) return errResult("to_index 越界（0..${entries.lastIndex}）。")
            entries.removeAt(idx)
            entries.add(toIndex, updated)
        }
        val warn = if (unknown.isEmpty()) "" else "\n⚠ 以下键不认识、已忽略：${unknown.joinToString(", ")}"
        return save(preset, normalize(entries), "已更新条目 $entryId", warn)
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val presetId = args.strOrNull("parent_id") ?: args.strOrNull("preset_id")
            ?: return errResult("缺少 parent_id（预设 id）。")
        val entryId = args.strOrNull("id") ?: args.strOrNull("identifier")
            ?: return errResult("缺少条目 id（identifier）。")
        val preset = deps.presets.getById(presetId) ?: return errResult("预设不存在（$presetId）。")
        val entries = preset.entries.toMutableList()
        val idx = entries.indexOfFirst { it.identifier == entryId }
        if (idx < 0) return errResult("条目不存在（identifier=$entryId）。")
        if (entries[idx].marker) return errResult("结构性槽位「${entries[idx].name}」不允许删除。")
        entries.removeAt(idx)
        return save(preset, normalize(entries), "已删除条目 $entryId")
    }

    private suspend fun save(
        base: TavernPreset,
        entries: List<PresetEntry>,
        note: String,
        suffix: String = "",
    ): ToolResultContent = runSuspendCatching { deps.presets.upsert(base.copy(entries = entries)) }.fold(
        onSuccess = { okResult("✅ $note（预设 ${base.id}，现 ${entries.size} 条）。下一个请求起生效。$suffix") },
        onFailure = { errResult("写入失败：${it.message}") },
    )

    private fun normalize(list: List<PresetEntry>): List<PresetEntry> =
        (list.filter { it.mounted } + list.filterNot { it.mounted })
            .mapIndexed { i, e -> e.copy(entryIndex = i) }

    private companion object {
        val VALID_ROLES = setOf("system", "user", "assistant")
    }
}
