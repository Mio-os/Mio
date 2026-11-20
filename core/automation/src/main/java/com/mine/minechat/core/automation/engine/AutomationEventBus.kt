package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.automation.AutomationEventPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

// 事件总线（薄层，2026-11-09 通用任务系统重构 D1 接活）：框架各处状态变迁 → 发射事件（可带载荷）→
// 编排器订阅派发所有命中的启用任务。取代记忆沉淀的六路直连触发——触发点只发事件，不关心谁在听。
class AutomationEventBus : AutomationEventPort {

    // 订阅者：事件名 → 处理器列表（处理器收 (事件名, 载荷)）
    private val subscribers = mutableMapOf<String, MutableList<(String, String?) -> Unit>>()
    private val allSubscribers = mutableListOf<(String, String?) -> Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    // 订阅指定事件集（OR 语义）
    fun subscribe(events: Set<String>, handler: (String, String?) -> Unit) {
        synchronized(subscribers) {
            events.forEach { event ->
                subscribers.getOrPut(event) { mutableListOf() } += handler
            }
        }
    }

    // 订阅全部事件（编排器用：命中哪些任务由 DB 现查，不在订阅期定死）
    fun subscribeAll(handler: (String, String?) -> Unit) {
        synchronized(subscribers) { allSubscribers += handler }
    }

    fun unsubscribe(handler: (String, String?) -> Unit) {
        synchronized(subscribers) {
            subscribers.values.forEach { it.remove(handler) }
            allSubscribers.remove(handler)
        }
    }

    // 发射事件（异步，不阻塞发射点；载荷 = 事件上下文，如 turn_finished 的 sessionId）
    override fun turnCommitted(sessionId: String, replyId: String) =
        emit(com.mine.minechat.core.model.AutomationEvent.TURN_COMMITTED,
            kotlinx.serialization.json.Json.encodeToString(listOf(sessionId, replyId)))

    override fun emit(event: String, payload: String?) {
        val handlers = synchronized(subscribers) {
            subscribers[event].orEmpty() + allSubscribers.toList()
        }
        handlers.forEach { handler ->
            scope.launch { handler(event, payload) }
        }
    }
}

// UI 刷新通知。投递与结算本身经 AutomationTurnPort。
class AutomationDeliverBus : com.mine.minechat.core.domain.automation.AutomationResultNotices {
    private val _updatedSessions = MutableSharedFlow<String>(extraBufferCapacity = 16)
    override val updatedSessions: SharedFlow<String> = _updatedSessions

    fun resultSaved(sessionId: String) { _updatedSessions.tryEmit(sessionId) }
}
