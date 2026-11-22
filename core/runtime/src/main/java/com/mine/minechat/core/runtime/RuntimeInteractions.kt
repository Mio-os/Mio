package com.mine.minechat.core.runtime

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.AgentInteractions
import com.mine.minechat.core.domain.session.InteractionClient
import com.mine.minechat.core.domain.tool.QuestionBus
import com.mine.minechat.core.domain.tool.SessionPermissions
import com.mine.minechat.core.domain.tool.runRoot
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class RuntimeInteractions(
    private val sessions: SessionRepository,
    private val questions: QuestionBus,
    private val permissions: SessionPermissions,
) : AgentInteractions {
    fun awaitingConfirmation(rootSessionId: String) = combine(questions.pending, permissions.pending(rootSessionId)) { prompts, approvals ->
        approvals.isNotEmpty() || prompts.any { it.rootSessionId == rootSessionId }
    }.distinctUntilChanged()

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
        override fun resolveApproval(requestId: String, allow: Boolean) {
            check(!closed) { "交互通道已关闭" }
            permissions.resolve(rootSessionId, requestId, allow)
        }

        @Synchronized
        override fun close() {
            if (closed) return
            closed = true
            host.close()
        }
    }
}
