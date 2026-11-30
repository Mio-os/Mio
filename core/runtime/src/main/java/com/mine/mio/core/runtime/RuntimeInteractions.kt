package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.tool.QuestionBus
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.runRoot
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class RuntimeInteractions(
    private val sessions: SessionRepository,
    private val questions: QuestionBus,
    private val permissions: SessionPermissions,
) : AgentInteractions {
    fun awaitingConfirmation(rootSessionId: String) = combine(questions.pending, permissions.pending(rootSessionId)) { prompts, approvals ->
        approvals.isNotEmpty() || prompts.any { it.rootSessionId == rootSessionId }
    }.distinctUntilChanged()

    suspend fun isAwaitingConfirmationNow(rootSessionId: String): Boolean =
        awaitingConfirmation(rootSessionId).first()

    override suspend fun attach(sessionId: String): InteractionClient? {
        if (sessions.getById(sessionId) == null) return null
        val root = sessions.runRoot(sessionId)
        return Client(root, permissions.attachApprovalHost(root))
    }

    private inner class Client(
        override val rootSessionId: String,
        private val host: AutoCloseable,
    ) : InteractionClient {
        private var closed = false
        override val questions = this@RuntimeInteractions.questions.pending
            .map { values -> values.filter { it.rootSessionId == rootSessionId } }.distinctUntilChanged()
        override val approvals = permissions.pending(rootSessionId)

        @Synchronized
        override fun answer(questionId: String, value: String) {
            check(!closed) { "交互通道已关闭" }
            this@RuntimeInteractions.questions.answer(rootSessionId, questionId, value)
        }

        @Synchronized
        override fun resolveApproval(requestId: String, allow: Boolean, rememberPattern: String?) {
            check(!closed) { "交互通道已关闭" }
            permissions.resolve(rootSessionId, requestId, allow, rememberPattern)
        }

        @Synchronized
        override fun close() {
            if (closed) return
            closed = true
            host.close()
        }
    }
}
