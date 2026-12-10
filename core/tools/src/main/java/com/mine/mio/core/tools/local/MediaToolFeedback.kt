package com.mine.mio.core.tools.local

import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.model.RunContext
import kotlinx.serialization.json.*

internal const val MEDIA_BACKGROUND_DESCRIPTION =
    "默认完成或失败后自动通知本会话并返回结果；可继续其他工作，无其他工作时请结束当前轮等待通知，不要反复查询。"

internal const val MEDIA_QUERY_INSTRUCTION =
    "供用户询问进度、排查异常或读取静默任务结果时查询；状态由后台更新，不要反复调用查询工具等待完成。"

internal fun mediaBackgroundInstruction(notify: Boolean): String = if (notify) {
    "完成或失败后会自动通知本会话并返回结果；可继续其他工作，无其他工作时请结束当前轮等待通知，不要反复查询。"
} else {
    "此任务为静默后台作业，不自动通知；需要结果时按任务 ID 查询，不要反复查询等待完成。"
}

// 保持任务回执为完整 JSON，聊天任务卡与流程继续按 task_id 识别。
internal fun mediaTaskReceipt(receipt: String, notify: Boolean? = null): String = buildJsonObject {
    Json.parseToJsonElement(receipt).jsonObject.forEach { (key, value) -> put(key, value) }
    if (notify != null) put("notification", if (notify) "automatic" else "silent")
    put("instruction", notify?.let(::mediaBackgroundInstruction) ?: MEDIA_QUERY_INSTRUCTION)
}.toString()

internal fun mediaNotifySchema(): JsonObject = buildJsonObject {
    put("type", "boolean")
    put("description", "完成或失败后是否自动通知本会话；默认开启，静默运行默认关闭。false 只关闭通知，不改变后台执行。")
}

// 工作流已占用 notify 时保留其参数语义，宿主通知沿用运行上下文。
private fun ComfyWorkflow.ownsNotify() = parameters.any { it.key == "notify" }

internal fun JsonObject.mediaNotify(context: RunContext, graph: ComfyWorkflow? = null): Boolean =
    if (graph?.ownsNotify() == true) !context.silentBackgroundJobs
    else (this["notify"] as? JsonPrimitive)?.content?.let { !it.equals("false", ignoreCase = true) }
        ?: !context.silentBackgroundJobs

internal fun ComfyWorkflow.mediaToolArguments(arguments: JsonObject): JsonObject =
    if (ownsNotify()) arguments else JsonObject(arguments - "notify")

internal fun ComfyWorkflow.mediaToolSchema(): JsonObject {
    val schema = schema()
    if (ownsNotify()) return schema
    return JsonObject(
        schema + (
            "properties" to JsonObject(
                schema.getValue("properties").jsonObject +
                    ("notify" to mediaNotifySchema()),
            )
        ),
    )
}

// 提交返回后回读一次终态，与状态流共享领取权；旧终态不自行唤醒会话。
internal class MediaTaskSettlements {
    private data class Origin(val context: RunContext, val notify: Boolean, val sourceTool: String)
    private val origins = mutableMapOf<String, Origin>()
    private val delivered = mutableSetOf<String>()

    @Synchronized
    fun track(id: String, context: RunContext, notify: Boolean, sourceTool: String): Boolean {
        if (id in delivered) return false
        origins[id] = Origin(context, notify, sourceTool)
        return true
    }

    @Synchronized
    fun seedActive(id: String) {
        origins.putIfAbsent(id, Origin(RunContext(), true, ""))
    }

    @Synchronized
    fun ready(event: AgentEvent): AgentEvent? {
        if (event.jobId in delivered) return null
        val origin = origins.remove(event.jobId) ?: return null
        delivered += event.jobId
        return event.copy(
            context = origin.context.continuation(),
            notify = origin.notify,
            sourceTool = origin.sourceTool.ifBlank { event.sourceTool },
        )
    }
}
