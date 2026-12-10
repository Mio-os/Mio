package com.mine.mio.core.automation.engine

import com.mine.mio.core.domain.automation.AutomationEventPort
import com.mine.mio.core.domain.harness.ServiceKey
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

// 自动化执行与调度策略配置（挂入 HarnessContext.services，默认值与既有行为一致）。
data class AutomationExecutionConfig(
    val beforeReplyTotalTimeoutMs: Long = 20_000L,
    val beforeReplyTaskTimeoutMs: Long = 15_000L,
    val afterReplyTimeoutMs: Long = 125_000L,
    val maxSteps: Int = 8,
    val tickIntervalMs: Long = 30_000L,
    val missThreshold: Int = 3,
) {
    companion object {
        val SERVICE_KEY: ServiceKey<AutomationExecutionConfig> =
            ServiceKey("automation.execution_config")
    }
}

// 事件总线（薄层，2026-11-09 通用任务系统重构 D1 接活）：框架各处状态变迁 → 发射事件（可带载荷）→
// 编排器订阅派发所有命中的启用任务。取代记忆沉淀的六路直连触发——触发点只发事件，不关心谁在听。
class AutomationEventBus(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
) : AutomationEventPort {

    private val subscribers = CopyOnWriteArrayList<(String, String?) -> Unit>()

    fun subscribeAll(handler: (String, String?) -> Unit) {
        subscribers.add(handler)
    }

    // 发射事件（异步，不阻塞发射点；载荷 = 事件上下文，如 turn_finished 的 sessionId）
    override fun turnCommitted(sessionId: String, replyId: String) =
        emit(
            com.mine.mio.core.model.AutomationEvent.TURN_COMMITTED,
            kotlinx.serialization.json.Json.encodeToString(listOf(sessionId, replyId)),
        )

    override fun emit(event: String, payload: String?) {
        subscribers.forEach { handler ->
            scope.launch { handler(event, payload) }
        }
    }
}

// UI 刷新通知。投递与结算本身经 AutomationTurnPort。
class AutomationDeliverBus : com.mine.mio.core.domain.automation.AutomationResultNotices {
    private val _updatedSessions = MutableSharedFlow<String>(extraBufferCapacity = 16)
    override val updatedSessions: SharedFlow<String> = _updatedSessions

    fun resultSaved(sessionId: String) {
        _updatedSessions.tryEmit(sessionId)
    }
}
