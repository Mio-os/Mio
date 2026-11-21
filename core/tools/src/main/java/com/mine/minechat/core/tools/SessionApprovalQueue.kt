package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.tool.ToolApprovalRequest
import com.mine.minechat.core.domain.tool.ToolCallContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import java.util.UUID

internal class SessionApprovalQueue {
    private data class Card(val root: String, val request: ToolApprovalRequest, val answer: CompletableDeferred<Boolean>)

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
                        cards.value.filter { it.root == sessionId }.forEach { it.answer.complete(false) }
                    } else {
                        hosts[sessionId] = host.copy(count = remaining)
                    }
                }
            }
        }
    }

    fun hostToken(sessionId: String): String? = synchronized(lock) { hosts[sessionId]?.token }

    fun pending(sessionId: String) = cards.map { entries -> entries.filter { it.root == sessionId }.map { it.request } }

    fun resolve(sessionId: String, id: String, allow: Boolean) {
        synchronized(lock) {
            cards.value.firstOrNull { it.root == sessionId && it.request.id == id }?.answer?.complete(allow)
        }
    }

    suspend fun ask(root: String, call: ToolCallContext): Boolean {
        val request = ToolApprovalRequest(
            UUID.randomUUID().toString(), call.sessionId, call.name, call.tool.approvalDisplay(call.arguments),
        )
        val card = Card(root, request, CompletableDeferred())
        synchronized(lock) {
            if (root !in hosts) return false
            cards.value += card
        }
        return try {
            card.answer.await()
        } finally {
            synchronized(lock) { cards.value = cards.value - card }
        }
    }
}
