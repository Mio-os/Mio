package com.mine.mio.core.flow.execution

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentRunResult
import com.mine.mio.core.agent.runtime.finalParts
import com.mine.mio.core.agent.runtime.markInterruptedTools
import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

// 执行增量与模型请求在途态只留内存；终局稍后由运行仓保存完整 parts。
class FlowTaskLive : com.mine.mio.core.domain.repository.FlowTaskProgress {
    private val snapshots = MutableStateFlow<Map<String, List<ChatMessagePart>>>(emptyMap())
    private val awaiting = MutableStateFlow<Set<String>>(emptySet())

    fun settledParts(taskId: String): List<ChatMessagePart> =
        finalParts(markInterruptedTools(snapshots.value[taskId].orEmpty()))

    override fun observe(taskId: String) = snapshots.map { it[taskId] }.distinctUntilChanged()

    override fun observeAwaiting(taskId: String) = awaiting.map { taskId in it }.distinctUntilChanged()

    fun listener(taskId: String, downstream: AgentLoopListener = AgentLoopListener.None): AgentLoopListener =
        object : AgentLoopListener by downstream {
            override fun onStepStart(turn: Int, step: Int) {
                awaiting.update { it + taskId }
                downstream.onStepStart(turn, step)
            }

            override fun onFirstToken() {
                awaiting.update { it - taskId }
                downstream.onFirstToken()
            }

            override fun onTools(turn: Int, step: Int, count: Int) {
                awaiting.update { it - taskId }
                downstream.onTools(turn, step, count)
            }

            override fun onCompleted(result: AgentRunResult) {
                awaiting.update { it - taskId }
                downstream.onCompleted(result)
            }

            override fun onTurnFailed(message: String) {
                awaiting.update { it - taskId }
                downstream.onTurnFailed(message)
            }

            override fun onTurnAborted() {
                awaiting.update { it - taskId }
                downstream.onTurnAborted()
            }

            override fun onPartsSnapshot(parts: List<ChatMessagePart>) {
                snapshots.update { it + (taskId to parts) }
                downstream.onPartsSnapshot(parts)
            }
        }

    fun clear(runId: String) {
        val prefix = "$runId/"
        snapshots.update { current -> current.filterKeys { !it.startsWith(prefix) } }
        awaiting.update { current -> current.filterNotTo(HashSet()) { it.startsWith(prefix) } }
    }
}
