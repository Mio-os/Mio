package com.mine.mio.core.tools

import com.mine.mio.core.domain.tool.ApprovalRememberOption
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import java.util.UUID

internal data class ApprovalAnswer(
    val allow: Boolean,
    val rememberPattern: String? = null,
)

internal class SessionApprovalQueue {
    private data class Card(
        val root: String,
        val request: ToolApprovalRequest,
        val answer: CompletableDeferred<ApprovalAnswer>,
    )

    private val lock = Any()
    private data class Host(val token: String, val count: Int)

    private val hosts = mutableMapOf<String, Host>()
    private val cards = MutableStateFlow<List<Card>>(emptyList())

    fun attach(sessionId: String): AutoCloseable {
        synchronized(lock) {
            val host = hosts[sessionId]
            hosts[sessionId] = if (host == null) Host(UUID.randomUUID().toString(), 1) else host.copy(count = host.count + 1)
        }
        var closed = false
        return AutoCloseable {
            synchronized(lock) {
                if (!closed) {
                    closed = true
                    val host = hosts.getValue(sessionId)
                    val remaining = host.count - 1
                    if (remaining == 0) {
                        hosts.remove(sessionId)
                        cards.value.filter { it.root == sessionId }.forEach { it.answer.complete(ApprovalAnswer(false)) }
                    } else {
                        hosts[sessionId] = host.copy(count = remaining)
                    }
                }
            }
        }
    }

    fun hostToken(sessionId: String): String? = synchronized(lock) { hosts[sessionId]?.token }

    fun pending(sessionId: String) = cards.map { entries -> entries.filter { it.root == sessionId }.map { it.request } }

    fun resolve(sessionId: String, id: String, allow: Boolean, rememberPattern: String? = null) {
        synchronized(lock) {
            val card = cards.value.firstOrNull { it.root == sessionId && it.request.id == id } ?: return
            // 安全守卫：仅接受与本次审批请求建议选项一致的 pattern，拒绝伪造或高危命令注入任意前缀
            val acceptedPattern = if (allow && rememberPattern != null &&
                rememberPattern == card.request.rememberOption?.pattern
            ) {
                rememberPattern
            } else {
                null
            }
            card.answer.complete(ApprovalAnswer(allow, acceptedPattern))
        }
    }

    suspend fun ask(
        root: String,
        call: ToolCallContext,
        rememberOption: ApprovalRememberOption? = null,
        riskWarning: String? = null,
    ): ApprovalAnswer {
        val request = ToolApprovalRequest(
            id = UUID.randomUUID().toString(),
            sessionId = call.sessionId,
            toolName = call.name,
            displayText = call.tool.approvalDisplay(call.arguments),
            rememberOption = rememberOption,
            riskWarning = riskWarning,
        )
        val card = Card(root, request, CompletableDeferred())
        synchronized(lock) {
            if (root !in hosts) return ApprovalAnswer(false)
            cards.value += card
        }
        return try {
            card.answer.await()
        } finally {
            synchronized(lock) { cards.value = cards.value - card }
        }
    }
}
