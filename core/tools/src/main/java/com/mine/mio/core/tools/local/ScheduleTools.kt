package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.schedule.ScheduleMath
import com.mine.mio.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.ExecutionKind
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// 定时唤醒·创建：五档时机之一 + 任务预设（后端 = 自动化 SESSION_WAKE 轨任务）。
class ScheduleCreateTool(
    repo: AutomationRepository,
    selection: ChatSelection,
    private val presets: PresetRepository,
) : ScheduleToolBase(repo, selection), Tool {

    override val definition = ToolDefinition(
        name = "schedule_create",
        description = "为当前会话创建按指定任务预设执行的定时任务。" +
            "after_seconds、at、daily、weekly、cron 必须且只能指定一种；周期任务初始停用。",
        inputSchema = scheduleJson(),
        source = ToolSource.LOCAL,
        group = SCHEDULE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sid = sessionId(call) ?: return err("定时唤醒缺少会话上下文（无选中会话）。")
        val presetId = arguments["preset_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val preset = presets.getById(presetId) ?: return err("请选择有效的任务预设 preset_id。")
        val title = arguments["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { preset.name }
        val now = System.currentTimeMillis()
        val timing = parseTiming(arguments, now)
            ?: return err("时机参数非法：五档（after_seconds/at/daily/weekly/cron）必须恰好给一种且合法。")
        if (timing.nextFireAt <= now) return err("触发时间必须晚于现在。")
        // 周期任务初始停用；一次性任务直接生效。
        val isRecurring = timing.trigger !is AutomationTrigger.At && timing.trigger !is AutomationTrigger.After
        val task = AutomationTask(
            id = "sched-" + UUID.randomUUID().toString().take(8),
            title = title.take(60),
            presetId = presetId,
            toolGroups = emptyList(),
            kind = AutomationKind.USER,
            enabled = !isRecurring,
            triggers = listOf(timing.trigger),
            anchorType = "SESSION",
            anchorId = sid,
            execution = ExecutionKind.SESSION_WAKE,
            createdAt = now,
            updatedAt = now,
            nextFireAt = timing.nextFireAt,
        )
        runSuspendCatching { repo.upsert(task) }.onFailure { return err("写入定时唤醒失败：${it.message}") }
        val state = if (isRecurring) "已停用 · 计划时间" else "下次"
        return ToolResultContent(
            "✅ 已创建定时唤醒 ${task.id} · $state ${ScheduleMath.format(timing.nextFireAt)}（${timing.describe}）\n预设：${preset.name}",
        )
    }
}

// 定时唤醒·列表：本会话全部 SESSION_WAKE 轨任务（启用中按下次时间排序）。
class ScheduleListTool(
    repo: AutomationRepository,
    selection: ChatSelection,
) : ScheduleToolBase(repo, selection), Tool {

    override val definition = ToolDefinition(
        name = "schedule_list",
        description = "列出当前会话定时任务的 ID、名称及下次时间或停用状态。",
        inputSchema = buildJsonObject { put("type", "object"); put("properties", buildJsonObject { }) },
        source = ToolSource.LOCAL,
        group = SCHEDULE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sid = sessionId(call) ?: return err("定时唤醒缺少会话上下文（无选中会话）。")
        val all = runSuspendCatching { repo.tasks.first() }.getOrDefault(emptyList())
            .filter { it.anchorId == sid && it.execution == ExecutionKind.SESSION_WAKE }
            .sortedWith(compareBy({ !it.enabled }, { it.nextFireAt ?: Long.MAX_VALUE }))
        if (all.isEmpty()) return ToolResultContent("⏰ 当前会话没有定时唤醒。")
        val lines = all.joinToString("\n") { s ->
            val state = if (s.enabled) ScheduleMath.format(s.nextFireAt ?: 0) else "已停用"
            "- ${s.id} · $state · ${s.title}"
        }
        return ToolResultContent("⏰ 当前会话定时唤醒（${all.size} 条）\n$lines")
    }
}

// 定时唤醒·删除：只能删当前会话名下的条目。
class ScheduleDeleteTool(
    repo: AutomationRepository,
    selection: ChatSelection,
) : ScheduleToolBase(repo, selection), Tool {

    override val definition = ToolDefinition(
        name = "schedule_delete",
        description = "按 ID 删除当前会话的定时任务。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { put("id", buildJsonObject { put("type", "string") }) })
            put("required", buildJsonArray { add("id") })
        },
        source = ToolSource.LOCAL,
        group = SCHEDULE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sid = sessionId(call) ?: return err("定时唤醒缺少会话上下文（无选中会话）。")
        val id = arguments["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (id.isEmpty()) return err("缺少参数 id。")
        val target = runSuspendCatching { repo.getById(id) }.getOrNull()
        if (target == null || target.anchorType != "SESSION" || target.anchorId != sid || target.execution != ExecutionKind.SESSION_WAKE) return err("未找到定时唤醒 $id（可能已被删除或属于其他会话）。")
        runSuspendCatching { repo.delete(id) }.onFailure { return err("删除失败：${it.message}") }
        return ToolResultContent("✅ 已删除定时唤醒 $id。")
    }
}

// 定时唤醒·修改：预设、名称、启停；五档时机任给一种则重算下次触发。
class ScheduleUpdateTool(
    repo: AutomationRepository,
    selection: ChatSelection,
    private val presets: PresetRepository,
) : ScheduleToolBase(repo, selection), Tool {

    override val definition = ToolDefinition(
        name = "schedule_update",
        description = "修改当前会话定时任务的预设、名称、启用状态或触发时间，未传字段保持不变。" +
            "指定时间时只能选择 after_seconds、at、daily、weekly、cron 中的一种。",
        inputSchema = buildJsonObject {
            put(
                "properties",
                buildJsonObject {
                    scheduleJson().getValue("properties").jsonObject.forEach { (key, value) -> put(key, value) }
                    put("id", buildJsonObject { put("type", "string"); put("description", "当前会话定时任务 ID") })
                    put("enabled", buildJsonObject { put("type", "boolean"); put("description", "true 启用，false 停用") })
                },
            )
            put("type", "object")
            put("required", buildJsonArray { add("id") })
        },
        source = ToolSource.LOCAL,
        group = SCHEDULE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sid = sessionId(call) ?: return err("定时唤醒缺少会话上下文（无选中会话）。")
        val id = arguments["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (id.isEmpty()) return err("缺少参数 id。")
        val current = runSuspendCatching { repo.getById(id) }.getOrNull()
        if (current == null || current.anchorType != "SESSION" || current.anchorId != sid || current.execution != ExecutionKind.SESSION_WAKE) return err("未找到定时唤醒 $id（可能已被删除或属于其他会话）。")
        val now = System.currentTimeMillis()
        val hasTiming = arguments.containsKey("after_seconds") || arguments.containsKey("at") ||
            arguments.containsKey("daily") || arguments.containsKey("weekly") ||
            arguments.containsKey("cron")
        val timing = if (hasTiming) parseTiming(arguments, now)
            ?: return err("时机参数非法：五档（after_seconds/at/daily/weekly/cron）必须恰好给一种且合法。")
        else null
        val title = arguments["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
        val presetId = arguments["preset_id"]?.jsonPrimitive?.contentOrNull?.trim()
        if (presetId != null && presets.getById(presetId) == null) return err("请选择有效的任务预设 preset_id。")
        val enabled = arguments["enabled"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
        val updated = current.copy(
            title = title?.take(60) ?: current.title,
            presetId = presetId ?: current.presetId,
            presetBindingRequired = presetId == null && current.presetBindingRequired,
            enabled = enabled ?: current.enabled,
            triggers = timing?.let { listOf(it.trigger) } ?: current.triggers,
            nextFireAt = timing?.nextFireAt ?: current.nextFireAt,
            updatedAt = now,
        )
        runSuspendCatching { repo.upsert(updated) }.onFailure { return err("修改失败：${it.message}") }
        val whenText = if (updated.enabled) "下次 ${ScheduleMath.format(updated.nextFireAt ?: 0)}" else "已停用"
        return ToolResultContent("✅ 已更新定时唤醒 ${updated.id} · $whenText")
    }
}
