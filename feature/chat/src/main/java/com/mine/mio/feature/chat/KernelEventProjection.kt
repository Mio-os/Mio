package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

internal class KernelEventProjection(
    presentation: AgentPresentation,
    private val writer: ChatTimelineWriter,
    private val errorEvents: MutableSharedFlow<String>,
    scope: CoroutineScope,
    scopedSessionId: String? = null,
    // 非阻塞结束回调：宿主异步触发 latest-wins reload 并在完成后摘除 replyId，绝不阻塞事件主收集器（C12.2）。
    onEnded: (sessionId: String, replyId: String?) -> Unit = { _, replyId -> replyId?.let(writer::remove) },
) {
    init {
        scope.launch {
            presentation.events.collect { event ->
                if (scopedSessionId != null && event.sessionId != scopedSessionId) return@collect
                try {
                    when (event) {
                        is AgentDisplayEvent.Started -> anchor(event.sessionId, event.replyId, allowResurrect = true)
                        is AgentDisplayEvent.Ended -> {
                            // 先同步刷出窗口内最后 ≤16ms 尾帧，避免交接丢尾字与打断终态复用（A12）。
                            event.replyId?.let(writer::flush)
                            onEnded(event.sessionId, event.replyId)
                        }
                        is AgentDisplayEvent.Parts -> {
                            val id = anchor(event.sessionId, event.replyId, allowResurrect = false) ?: return@collect
                            writer.updateParts(id, event.parts)
                        }
                        is AgentDisplayEvent.Stats -> {
                            val id = anchor(event.sessionId, event.replyId, allowResurrect = false) ?: return@collect
                            writer.updateLiveStats(id, event.usage, event.stats)
                        }
                        is AgentDisplayEvent.Failed -> if (event.runId == null) errorEvents.tryEmit(event.message)
                        is AgentDisplayEvent.HookExecuted -> Unit
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    // 异常隔离：单次事件处理失败不得终止全应用事件收集器（C11）。
                    MineLog.w("KernelEventProjection", "处理展示事件失败", error)
                    errorEvents.tryEmit(error.message ?: "事件处理失败")
                }
            }
        }
    }

    private fun anchor(sessionId: String, replyId: String?, allowResurrect: Boolean): String? {
        val id = replyId ?: return writer.liveFor(sessionId)?.replyId
        if (!allowResurrect && writer.isFinished(id)) return null
        if (writer.live(id) == null) writer.register(replyId = id, sessionId = sessionId, assistantId = "")
        return id
    }
}
