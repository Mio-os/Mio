package com.mine.minechat.core.network.chat

import com.mine.minechat.core.domain.session.RequestSnapshot
import com.mine.minechat.core.domain.session.SessionTrace
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.ReportedTokens
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class RequestTiming(private val trace: SessionTrace) {
    private val start = trace.elapsed()
    private var first: Long? = null
    private var last: Long? = null
    private var lastAt: Long? = null
    private var firstKind: String? = null
    private var lastKind: String? = null
    private var statusCode: Int? = null
    private var tokens: ReportedTokens? = null
    private var status: String? = null
    private var error: String? = null

    fun content(kind: String) {
        lastAt = System.currentTimeMillis()
        lastKind = kind
        val offset = trace.elapsed()
        if (first == null) {
            first = offset
            firstKind = kind
            trace.event("request/first") { put("firstMs", offset - start); put("kind", kind) }
        }
        last = offset
    }

    fun accept(event: ChatStreamEvent) {
        when (event) {
            is ChatStreamEvent.TextDelta -> if (event.text.isNotEmpty()) content("text")
            is ChatStreamEvent.ThinkingDelta -> if (event.text.isNotEmpty()) content("thinking")
            is ChatStreamEvent.Done -> { tokens = event.usage?.reported; status = "completed" }
            is ChatStreamEvent.Failed -> { status = "failed"; error = event.message; statusCode = event.statusCode }
            else -> Unit
        }
    }

    fun usage(reported: ReportedTokens?) { tokens = reported }

    fun failed(message: String?) { error = message; status = "failed" }

    fun finish(cancelled: Boolean) = trace.event("request/end") {
        put("status", status ?: if (cancelled) "cancelled" else "failed")
        put("error", error); put("statusCode", statusCode)
        put("lastAt", lastAt); put("firstKind", firstKind); put("lastKind", lastKind)
        put("startOffsetMs", start); put("durationMs", trace.elapsed() - start)
        put("firstMs", first?.minus(start))
        put("lastMs", last?.minus(start))
        put("decodeMs", first?.let { last?.minus(it) })
        put("input", tokens?.totalInput); put("output", tokens?.output)
        put("cacheRead", tokens?.read); put("cacheWrite", tokens?.write)
    }

    companion object {
        suspend fun start(request: ChatStreamRequest): RequestTiming? {
            val parent = coroutineContext[SessionTrace] ?: return null
            val id = UUID.randomUUID().toString()
            val hash = coroutineContext[RequestSnapshot]?.capture?.invoke(request.messages)
            val scope = parent.child { buildJsonObject { put("requestId", id); put("model", request.modelId) } }
            return RequestTiming(scope).also {
                scope.event("request/start") { put("provider", request.provider.type.name); put("hash", hash) }
            }
        }
    }
}
