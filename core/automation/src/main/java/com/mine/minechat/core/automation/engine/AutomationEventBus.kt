package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.model.AutomationEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

// 事件总线（薄层）：框架各处状态变迁 → 发射事件 → 订阅者（自动化任务）接收。
// 取代记忆沉淀的六路直连触发——触发点只发事件，不关心谁在听。
class AutomationEventBus {

    // 订阅者：事件名 → 处理器列表
    private val subscribers = mutableMapOf<String, MutableList<(String) -> Unit>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // 订阅事件（事件名集合 OR 语义，每个事件名都会收到回调）
    fun subscribe(events: Set<String>, handler: (String) -> Unit) {
        synchronized(subscribers) {
            events.forEach { event ->
                subscribers.getOrPut(event) { mutableListOf() } += handler
            }
        }
    }

    // 取消订阅
    fun unsubscribe(handler: (String) -> Unit) {
        synchronized(subscribers) {
            subscribers.values.forEach { it.remove(handler) }
        }
    }

    // 发射事件（异步，不阻塞发射点）
    fun emit(event: String) {
        synchronized(subscribers) {
            subscribers[event]?.toList()
        }?.forEach { handler ->
            scope.launch { handler(event) }
        }
    }
}

// Deliver 轨投递请求（编排器 → 壳层桥 → 程序化提交口）
data class DeliverRequest(
    val taskId: String,
    val sessionId: String,
    val prompt: String,
)

// Deliver 总线：编排器发射投递请求，壳层收集并桥进 ChatProgrammaticTurns（同 ScheduleRuntime→ScheduleWiring 模式）
class AutomationDeliverBus {
    private val _requests = MutableSharedFlow<DeliverRequest>(extraBufferCapacity = 16)
    val requests: SharedFlow<DeliverRequest> = _requests.asSharedFlow()

    fun emit(request: DeliverRequest) {
        _requests.tryEmit(request)
    }
}
