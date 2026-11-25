package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.model.RunContext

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
        val origin = origins.remove(event.jobId)
        if (origin == null) return null
        delivered += event.jobId
        return event.copy(context = origin.context.continuation(), notify = origin.notify,
            sourceTool = origin.sourceTool.ifBlank { event.sourceTool })
    }
}
