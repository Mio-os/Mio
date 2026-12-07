package com.mine.mio.core.agent.orchestrate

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

class UserTurnPreparation(
    private val messages: MessageRepository,
    private val sessions: SessionRepository,
    private val budget: ContextBudget,
    private val greetings: GreetingSeeder,
    private val changed: (String) -> Unit,
) {
    suspend fun prepare(request: TurnRequest.Send, resolution: SessionResolution.Resolved): TurnRequest.Send {
        val input = requireNotNull(request.prepareUser)
        val sid = request.sessionId
        val assistant = resolution.assistant
        val history = withContext(NonCancellable) {
            val current = messages.getTimeline(sid).messages
            if (current.isNotEmpty()) current else {
                val greeting = input.greeting ?: GreetingPreview(greetings.resolveGreetings(assistant))
                val anchor = greetings.persistPending(sid, UUID.randomUUID().toString(), assistant, greeting, assistant.id)
                if (anchor == null) current else messages.getTimeline(sid).messages
            }
        }
        val text = request.input.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val budgetResult = try {
            budget.fold(assistant, sid, history, Trigger.Auto, text)
        } catch (_: CancellationException) {
            null
        }
        val message = withContext(NonCancellable) {
            messages.appendUser(sid, input.messageId, request.input)
                .also { sessions.touch(sid) }
        }
        changed(sid)
        coroutineContext.ensureActive()
        val compressed = budgetResult as? BudgetOutcome.Compressed
        val promptChain = when (val result = budgetResult) {
            is BudgetOutcome.Compressed -> result.chain
            is BudgetOutcome.Pruned -> result.chain
            else -> null
        }
        val compactReminder = compressed?.injectedContexts?.let {
            com.mine.mio.core.domain.lifecycle.SessionContextDiff()
                .project(it, com.mine.mio.core.domain.lifecycle.SessionLifecycleSource.COMPACT)
        }
        return request.copy(
            input = message.parts,
            persistedUserId = input.messageId,
            promptHistory = promptChain ?: history,
            sessionReminders = if (compactReminder == null) request.sessionReminders else request.sessionReminders + compactReminder,
            prepareUser = null,
        )
    }
}
