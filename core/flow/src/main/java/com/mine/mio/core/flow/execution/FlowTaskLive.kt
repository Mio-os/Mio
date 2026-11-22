package com.mine.mio.core.flow.execution

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.runtime.finalParts
import com.mine.mio.core.agent.runtime.markInterruptedTools
import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

// 执行增量只留内存；终局稍后由运行仓保存完整 parts。
class FlowTaskLive : com.mine.mio.core.domain.repository.FlowTaskProgress {
    private val snapshots = MutableStateFlow<Map<String, List<ChatMessagePart>>>(emptyMap())

    fun settledParts(taskId: String): List<ChatMessagePart> =
        finalParts(markInterruptedTools(snapshots.value[taskId].orEmpty()))

    override fun observe(taskId: String) = snapshots.map { it[taskId] }.distinctUntilChanged()

    fun listener(taskId: String, downstream: AgentLoopListener = AgentLoopListener.None): AgentLoopListener =
        object : AgentLoopListener by downstream {
            override fun onPartsSnapshot(parts: List<ChatMessagePart>) {
                snapshots.update { it + (taskId to parts) }
                downstream.onPartsSnapshot(parts)
            }
        }

    fun clear(runId: String) {
        snapshots.update { current -> current.filterKeys { !it.startsWith("$runId/") } }
    }
}
