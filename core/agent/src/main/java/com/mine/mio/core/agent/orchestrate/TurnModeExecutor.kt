package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.session.SessionResolution
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.RunMode
import java.util.concurrent.ConcurrentHashMap

data class TurnSendContext(
    val request: TurnRequest.Send,
    val listener: AgentLoopListener,
    val identity: TurnIdentity,
    val resolution: SessionResolution.Resolved,
    val receipts: ReceiptDelivery?,
)

data class TurnRegenerateContext(
    val request: TurnRequest.Regenerate,
    val listener: AgentLoopListener,
    val resolution: SessionResolution.Resolved,
    val timeline: List<ChatMessage>,
    val targetIndex: Int,
)

// 可插拔执行模式策略：FREE / FLOW 或未来扩展模式统一注册，TurnPipelines 不再写死模式分支。
interface TurnModeExecutor {
    val mode: RunMode

    suspend fun executeSend(context: TurnSendContext)

    suspend fun executeRegenerate(context: TurnRegenerateContext)
}

// 执行模式注册表：支持装配期及运行期动态注册/替换对应 RunMode 的执行体。
class TurnModeRegistry(initial: List<TurnModeExecutor> = emptyList()) {
    private val executors = ConcurrentHashMap<RunMode, TurnModeExecutor>()

    init {
        initial.forEach(::register)
    }

    fun register(executor: TurnModeExecutor) {
        executors[executor.mode] = executor
    }

    fun unregister(mode: RunMode) {
        executors.remove(mode)
    }

    fun resolve(mode: RunMode): TurnModeExecutor? = executors[mode]

    fun registeredModes(): Set<RunMode> = executors.keys.toSet()
}
