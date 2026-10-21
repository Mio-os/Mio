package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.model.ChatMessagePart
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 事件喂回接线（T6 事件喂回 v2，进程级单例）：收 [AgentEventBus]——
 *  - 目标会话**可见且空闲**（草稿空）→ 把事件文本灌草稿并走正常发送（显式用户消息拉起一轮）；
 *  - 否则 → 先作为 user 消息落库排队（模型下一轮可见），不打断在飞生成。
 * 只走显式消息，零协议改动；节流 = 每条事件只投一次（事件不是真相，子代理面板/文件仍是）。
 */
internal class AgentEventWiring(
    private val host: ChatGenerationHost,
    private val bus: AgentEventBus,
    private val messages: MessageRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch {
            bus.events.collect { event ->
                val state = host.uiState.value
                val canRunNow = state.sessionId == event.sessionId && !state.generating && state.draft.isBlank()
                if (canRunNow) {
                    host.onDraftChange(event.text)
                    host.onSendClick()
                } else {
                    runCatching {
                        val tail = messages.getTimeline(event.sessionId).messages.lastOrNull()?.id
                        messages.appendUser(
                            sessionId = event.sessionId,
                            id = "event-" + UUID.randomUUID().toString().take(8),
                            parts = listOf(ChatMessagePart.Text(event.text)),
                            parentId = tail,
                        )
                    }
                }
            }
        }
    }
}
