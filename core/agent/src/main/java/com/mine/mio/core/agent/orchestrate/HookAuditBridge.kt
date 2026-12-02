package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.domain.lifecycle.HookExecutionRecord
import com.mine.mio.core.session.SessionRecorder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 将钩子执行审计事实写入会话事件日志（hook/run），并同步经 AgentLoopListener 投影到内核事件流与多端 SSE。
fun SessionRecorder.hookAuditSink(
    fallbackSessionId: String,
    listener: AgentLoopListener? = null,
): (HookExecutionRecord) -> Unit = { record ->
    val sid = record.sessionId?.takeIf { it.isNotBlank() } ?: fallbackSessionId
    custom(
        sid,
        "hook/run",
        buildJsonObject {
            put("hookId", record.hookId)
            put("event", record.event)
            put("outcome", record.outcome.name.lowercase())
            put("durationMs", record.durationMs)
            record.detail?.let { put("detail", it) }
            record.runId?.let { put("runId", it) }
        },
    )
    listener?.onHookExecuted(if (record.sessionId.isNullOrBlank()) record.copy(sessionId = sid) else record)
}
