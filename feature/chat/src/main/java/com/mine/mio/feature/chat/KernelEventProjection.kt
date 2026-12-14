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
    private val store: ChatTimelineStore,
    private val errorEvents: MutableSharedFlow<String>,
    scope: CoroutineScope,
    scopedSessionId: String? = null,
    // 非阻塞结束回调：仅在终态尚未由 commitReply 原位升格时触发一次兜底 reload，绝不阻塞事件主收集器（C12.2）。
    onEnded: (sessionId: String, replyId: String?) -> Unit = { sid, replyId -> store.finishReply(sid, replyId) },
) {
    init {
        scope.launch {
            presentation.events.collect { event ->
                if (scopedSessionId != null && event.sessionId != scopedSessionId) return@collect
                try {
                    when (event) {
                        is AgentDisplayEvent.Started -> store.onReplyStarted(event.sessionId, event.replyId)
                        is AgentDisplayEvent.Ended -> {
                            // 先同步刷出窗口内最后 ≤16ms 尾帧，避免交接丢尾字与打断终态复用（A12）。
                            event.replyId?.let(store::flush)
                            onEnded(event.sessionId, event.replyId)
                        }
                        is AgentDisplayEvent.Parts -> store.submitParts(event.sessionId, event.replyId, event.parts)
                        is AgentDisplayEvent.PartDeltas -> store.submitPartDeltas(event.sessionId, event.replyId, event.deltas)
                        is AgentDisplayEvent.Stats -> store.submitStats(event.sessionId, event.replyId, event.usage, event.stats)
                        is AgentDisplayEvent.Failed -> {
                            store.clearPendingOnFailure(event.sessionId)
                            if (event.runId == null) errorEvents.tryEmit(event.message)
                        }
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
}
