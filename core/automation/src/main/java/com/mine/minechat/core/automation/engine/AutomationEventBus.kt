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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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
    override fun emit(event: String, payload: String?) {
        val handlers = synchronized(subscribers) {
            subscribers[event].orEmpty() + allSubscribers.toList()
        }
        handlers.forEach { handler ->
            scope.launch { handler(event, payload) }
        }
    }
}

// Deliver 轨投递请求（编排器 → 壳层桥 → 程序化提交口）
data class DeliverRequest(
    val taskId: String,
    val sessionId: String,
    val prompt: String,
    val useFrozenConfig: Boolean = false,
)

// Deliver 总线：编排器发射投递请求，壳层收集并桥进 ChatProgrammaticTurns（同 ScheduleRuntime→ScheduleWiring 模式）
class AutomationDeliverBus {
    private val _requests = MutableSharedFlow<DeliverRequest>(extraBufferCapacity = 16)
    val requests: SharedFlow<DeliverRequest> = _requests
    private val _updatedSessions = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val updatedSessions: SharedFlow<String> = _updatedSessions

    fun resultSaved(sessionId: String) { _updatedSessions.tryEmit(sessionId) }

    fun emit(request: DeliverRequest) {
        _requests.tryEmit(request)
    }
}
