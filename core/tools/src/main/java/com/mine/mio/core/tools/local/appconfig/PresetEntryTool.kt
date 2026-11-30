package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching
// 条目级：只动指定条目，不让模型回吐整个预设（引擎侧 upsert 是整组重建，RMW 必须工具内做）。
class PresetEntryUpdateTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "preset_entry_update",
        description = "改预设里的单个条目。op：update（改字段）/ add（追加自定义条目）/ delete（删除）/ toggle（启停）/ move（重排到第 to_index 位）。" +
            "update 接受 name/content/role/enabled/mounted/injection_position/injection_depth/injection_order。" +
            "结构性槽位（marker=true）只允许 toggle/move，不允许 update/delete。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("preset_id", buildJsonObject { put("type", "string"); put("description", "预设 id") })
                    put("identifier", buildJsonObject { put("type", "string"); put("description", "条目 identifier（update/delete/toggle/move 必填）") })
                    put("op", buildJsonObject { put("type", "string"); put("description", "update|add|delete|toggle|move，缺省 update") })
                    put("name", buildJsonObject { put("type", "string"); put("description", "条目名") })
                    put("content", buildJsonObject { put("type", "string"); put("description", "条目正文（可含宏）") })
                    put("role", buildJsonObject { put("type", "string"); put("description", "system|user|assistant") })
                    put("enabled", buildJsonObject { put("type", "boolean"); put("description", "是否启用；add 默认 false，toggle 省略时反转当前值") })
                    put("mounted", buildJsonObject { put("type", "boolean"); put("description", "是否参与提示词组装；仅 update 可修改，add 固定为 true") })
                    put("injection_position", buildJsonObject { put("type", "integer"); put("description", "深度注入位置（缺省不深度注入）") })
                    put("injection_depth", buildJsonObject { put("type", "integer"); put("description", "深度") })
                    put("injection_order", buildJsonObject { put("type", "integer"); put("description", "同深度排序") })
                    put("to_index", buildJsonObject { put("type", "integer"); put("description", "move 的目标下标，从 0 开始，按完整条目列表计数；挂载条目最终仍排在未挂载条目前") })
                },
            )
            put("required", buildJsonArray { add("preset_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("preset_id") ?: return ToolResultContent("❌ 缺少 preset_id。", isError = true)
        val preset = deps.presets.getById(id) ?: return ToolResultContent("❌ 预设不存在（$id）。", isError = true)
        val op = (arguments.strOrNull("op") ?: "update").lowercase()
        val identifier = arguments.strOrNull("identifier")
        val entries = preset.entries.toMutableList()

        when (op) {
            "add" -> {
                val content = arguments.strOrNull("content").orEmpty()
                val entry = PresetEntry(
                    entryIndex = entries.size,
                    identifier = UUID.randomUUID().toString(),
                    name = arguments.strOrNull("name") ?: "新建条目",
                    role = arguments.strOrNull("role") ?: "system",
                    content = content,
                    enabled = arguments.boolOrNull("enabled") ?: false,
                    mounted = true,
                )
                entries += entry
                return save(preset, normalize(entries), "已追加条目 ${entry.identifier}")
            }
            "delete", "toggle", "move", "update" -> Unit
            else -> return ToolResultContent("❌ 未知 op：$op（update|add|delete|toggle|move）。", isError = true)
        }
        val idx = entries.indexOfFirst { it.identifier == identifier }
        if (idx < 0) return ToolResultContent("❌ 条目不存在（identifier=$identifier）。", isError = true)
        val old = entries[idx]
        if (old.marker && op in setOf("delete", "update")) {
            return ToolResultContent("❌ 结构性槽位「${old.name}」只允许启停或移动，不允许 $op。", isError = true)
        }
        when (op) {
            "delete" -> entries.removeAt(idx)
            "toggle" -> entries[idx] = old.copy(enabled = arguments.boolOrNull("enabled") ?: !old.enabled)
            "move" -> {
                val to = arguments.intOrNull("to_index") ?: return ToolResultContent("❌ move 需要 to_index。", isError = true)
                if (to !in entries.indices) return ToolResultContent("❌ to_index 越界（0..${entries.lastIndex}）。", isError = true)
                entries.removeAt(idx)
                entries.add(to, old)
            }
            else -> entries[idx] = old.copy(
                name = arguments.strOrNull("name") ?: old.name,
                content = arguments.strOrNull("content") ?: old.content,
                role = arguments.strOrNull("role") ?: old.role,
                enabled = arguments.boolOrNull("enabled") ?: old.enabled,
                mounted = arguments.boolOrNull("mounted") ?: old.mounted,
                injectionPosition = arguments.intOrNull("injection_position") ?: old.injectionPosition,
                injectionDepth = arguments.intOrNull("injection_depth") ?: old.injectionDepth,
                injectionOrder = arguments.intOrNull("injection_order") ?: old.injectionOrder,
            )
        }
        return save(preset, normalize(entries), "已${
            when (op) { "delete" -> "删除"; "toggle" -> "启停"; "move" -> "重排"; else -> "更新" }
        }条目 ${identifier ?: ""}")
    }

    private suspend fun save(base: TavernPreset, entries: List<PresetEntry>, note: String): ToolResultContent =
        runSuspendCatching { deps.presets.upsert(base.copy(entries = entries)) }.fold(
            onSuccess = { ToolResultContent("✅ $note（预设 ${base.id}，现 ${entries.size} 条）。下一个请求起生效。") },
            onFailure = { ToolResultContent("❌ 写入失败：${it.message}", isError = true) },
        )

    // 挂载在前、未挂载在后，entryIndex 重排（与 UI normalizeEntryOrder 同口径）
    private fun normalize(list: List<PresetEntry>): List<PresetEntry> =
        (list.filter { it.mounted } + list.filterNot { it.mounted })
            .mapIndexed { i, e -> e.copy(entryIndex = i) }
}

