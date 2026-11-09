package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.schedule.ScheduleMath
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ReturnPolicy
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 定时唤醒·创建：五档时机之一 + 到点注入的显式消息（后端 = 自动化 DELIVER 轨任务）。
class ScheduleCreateTool(
    repo: AutomationRepository,
    selection: ChatSelection,
) : ScheduleToolBase(repo, selection), Tool {

    override val definition = ToolDefinition(
        name = "schedule_create",
        description = "创建定时唤醒：到点把 message 作为显式用户消息注入当前会话并拉起一轮对话。" +
            "时机五档给且只给一种：after_seconds / at（yyyy-MM-dd HH:mm）/ daily（HH:mm）/ weekly（{time, weekdays}）/ cron（五字段）。" +
            "周期任务（daily/weekly/cron/every）创建后默认停用，需用户在设置›自动化页面启用后才生效。",
        inputSchema = scheduleJson(),
        source = ToolSource.LOCAL,
        group = SCHEDULE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sid = sessionId(call) ?: return err("定时唤醒缺少会话上下文（无选中会话）。")
        val message = arguments["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (message.isEmpty()) return err("message 不能为空。")
        val now = System.currentTimeMillis()
        val timing = parseTiming(arguments, now)
            ?: return err("时机参数非法：五档（after_seconds/at/daily/weekly/cron）必须恰好给一种且合法。")
        if (timing.nextFireAt <= now) return err("触发时间必须晚于现在。")
        // 创建审批：周期任务（持续触发风险高）默认停用，用户在自动化页一键启用；一次性任务直接生效
        val isRecurring = timing.trigger !is AutomationTrigger.At && timing.trigger !is AutomationTrigger.After
        val task = AutomationTask(
            id = "sched-" + UUID.randomUUID().toString().take(8),
            title = message.take(40),
            prompt = message,
            kind = AutomationKind.USER,
            enabled = !isRecurring,
            triggers = listOf(timing.trigger),
            anchorType = "SESSION",
            anchorId = sid,
            execution = ExecutionKind.DELIVER,
            returnPolicy = ReturnPolicy.TO_SESSION,
            createdAt = now,
            updatedAt = now,
            nextFireAt = timing.nextFireAt,
        )
        runCatching { repo.upsert(task) }.onFailure { return err("写入定时唤醒失败：${it.message}") }
        val approvalNote = if (isRecurring) "\n⚠️ 周期任务已创建但处于停用状态——请用户在 设置›自动化 页面启用。" else ""
        return ToolResultContent(
            "✅ 已创建定时唤醒 ${task.id} · 下次 ${ScheduleMath.format(timing.nextFireAt)}（${timing.describe}）\n内容：$message$approvalNote",
        )
    }
}

// 定时唤醒·列表：本会话全部 DELIVER 轨任务（启用中按下次时间排序）。
class ScheduleListTool(
    repo: AutomationRepository,
    selection: ChatSelection,
) : ScheduleToolBase(repo, selection), Tool {

    override val definition = ToolDefinition(
        name = "schedule_list",
        description = "列出当前会话的定时唤醒条目（含 id、下次触发时间、形态、内容摘要）。",
        inputSchema = buildJsonObject { put("type", "object"); put("properties", buildJsonObject { }) },
        source = ToolSource.LOCAL,
        group = SCHEDULE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sid = sessionId(call) ?: return err("定时唤醒缺少会话上下文（无选中会话）。")
        val all = runCatching { repo.tasks.first() }.getOrDefault(emptyList())
            .filter { it.anchorId == sid && it.execution == ExecutionKind.DELIVER }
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
        description = "删除一条定时唤醒（id 从 schedule_list 取；只能删当前会话名下的条目）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { put("id", buildJsonObject { put("type", "string") }) })
            put("required", buildJsonArray { add("id") })
        },
        source = ToolSource.LOCAL,
        group = SCHEDULE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sid = sessionId(call) ?: return err("定时唤醒缺少会话上下文（无选中会话）。")
        val id = arguments["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (id.isEmpty()) return err("缺少参数 id。")
        val target = runCatching { repo.getById(id) }.getOrNull()
        if (target == null || target.anchorId != sid) return err("未找到定时唤醒 $id（可能已被删除或属于其他会话）。")
        runCatching { repo.delete(id) }.onFailure { return err("删除失败：${it.message}") }
        return ToolResultContent("✅ 已删除定时唤醒 $id。")
    }
}

// 定时唤醒·修改：message 可改；五档时机任给一种则重算下次触发。
class ScheduleUpdateTool(
    repo: AutomationRepository,
    selection: ChatSelection,
) : ScheduleToolBase(repo, selection), Tool {

    override val definition = ToolDefinition(
        name = "schedule_update",
        description = "修改一条定时唤醒：message 可选（不传 = 不改）；五档时机任给一种则重算下次触发时间。",
        inputSchema = buildJsonObject {
            put(
                "properties",
                buildJsonObject {
                    put("id", buildJsonObject { put("type", "string") })
                    put("message", buildJsonObject { put("type", "string") })
                    put("after_seconds", buildJsonObject { put("type", "integer") })
                    put("at", buildJsonObject { put("type", "string") })
                    put("daily", buildJsonObject { put("type", "string") })
                    put("weekly", buildJsonObject { put("type", "object") })
                    put("cron", buildJsonObject { put("type", "string") })
                    put("enabled", buildJsonObject { put("type", "boolean") })
                },
            )
            put("type", "object")
            put("required", buildJsonArray { add("id") })
        },
        source = ToolSource.LOCAL,
        group = SCHEDULE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sid = sessionId(call) ?: return err("定时唤醒缺少会话上下文（无选中会话）。")
        val id = arguments["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (id.isEmpty()) return err("缺少参数 id。")
        val current = runCatching { repo.getById(id) }.getOrNull()
        if (current == null || current.anchorId != sid) return err("未找到定时唤醒 $id（可能已被删除或属于其他会话）。")
        val now = System.currentTimeMillis()
        val hasTiming = arguments.containsKey("after_seconds") || arguments.containsKey("at") ||
            arguments.containsKey("daily") || arguments.containsKey("weekly") ||
            arguments.containsKey("cron")
        val timing = if (hasTiming) parseTiming(arguments, now)
            ?: return err("时机参数非法：五档（after_seconds/at/daily/weekly/cron）必须恰好给一种且合法。")
        else null
        val message = arguments["message"]?.jsonPrimitive?.contentOrNull?.trim()
        val enabled = arguments["enabled"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
        val updated = current.copy(
            title = message?.takeIf { it.isNotEmpty() }?.take(40) ?: current.title,
            prompt = message?.takeIf { it.isNotEmpty() } ?: current.prompt,
            enabled = enabled ?: current.enabled,
            triggers = listOfNotNull(timing?.trigger ?: current.triggers.firstOrNull()),
            nextFireAt = timing?.nextFireAt ?: current.nextFireAt,
            updatedAt = now,
        )
        runCatching { repo.upsert(updated) }.onFailure { return err("修改失败：${it.message}") }
        val whenText = if (updated.enabled) "下次 ${ScheduleMath.format(updated.nextFireAt ?: 0)}" else "已停用"
        return ToolResultContent("✅ 已更新定时唤醒 ${updated.id} · $whenText")
    }
}
