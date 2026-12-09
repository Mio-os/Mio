package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.greeting.GreetingPreview
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.session.SessionResolution
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.model.ChatMessagePart
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

// 触顶同步压缩失败信号：由 TurnPipelines 捕获并向 UI 报错停下，绝不拿超限上下文强行发给模型。
internal class ForegroundCompactionFailedException(val reason: String) : RuntimeException(reason)

class UserTurnPreparation(
    private val messages: MessageRepository,
    private val sessions: SessionRepository,
    private val budget: ContextBudget,
    private val greetings: GreetingSeeder,
    private val changed: (String) -> Unit,
) {
    suspend fun prepare(
        request: TurnRequest.Send,
        resolution: SessionResolution.Resolved,
        listener: AgentLoopListener = AgentLoopListener.None,
    ): TurnRequest.Send {
        val input = requireNotNull(request.prepareUser)
        val sid = request.sessionId
        val assistant = resolution.effectiveAssistant
        val history = withContext(NonCancellable) {
            val current = messages.getTimeline(sid).messages
            if (current.isNotEmpty() || resolution.assistant == null) current else {
                val greeting = input.greeting ?: GreetingPreview(greetings.resolveGreetings(assistant))
                val anchor = greetings.persistPending(sid, UUID.randomUUID().toString(), assistant, greeting, assistant.id)
                if (anchor == null) current else messages.getTimeline(sid).messages
            }
        }
        val text = request.input.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val budgetResult = budget.fold(
            assistant = assistant,
            sessionId = sid,
            chain = history,
            trigger = Trigger.Auto,
            pendingInput = text,
            onStatus = { label ->
                if (label != null) listener.onActivityStarted(COMPACT_ACTIVITY_ID, COMPACT_STAGE, label)
                else listener.onActivityEnded(COMPACT_ACTIVITY_ID, COMPACT_STAGE)
            },
        )
        val message = withContext(NonCancellable) {
            messages.appendUser(sid, input.messageId, request.input)
                .also { sessions.touch(sid) }
        }
        changed(sid)
        coroutineContext.ensureActive()
        if (budgetResult is BudgetOutcome.Failed) {
            val reason = budgetResult.reason?.takeIf(String::isNotBlank) ?: "压缩失败"
            throw ForegroundCompactionFailedException("上下文压缩失败：$reason")
        }
        val compressed = budgetResult as? BudgetOutcome.Compressed
        val compactReminder = compressed?.injectedContexts?.let {
            com.mine.mio.core.domain.lifecycle.SessionContextDiff()
                .project(it, com.mine.mio.core.domain.lifecycle.SessionLifecycleSource.COMPACT)
        }
        return request.copy(
            input = message.parts,
            persistedUserId = input.messageId,
            promptHistory = compressed?.chain ?: history,
            sessionReminders = if (compactReminder == null) request.sessionReminders else request.sessionReminders + compactReminder,
            prepareUser = null,
        )
    }

    companion object {
        const val COMPACT_ACTIVITY_ID = "builtin.compaction"
        const val COMPACT_STAGE = "before_turn"
    }
}
