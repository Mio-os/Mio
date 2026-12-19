package com.mine.mio.core.network.chat

import com.mine.mio.core.domain.harness.HarnessDisposable
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.ProviderType
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

// 开放式 LLM 协议适配器注册表：取代 ChatStreamRepositoryImpl 内封闭的 when (ProviderType)。
// 支持按 protocolId（默认映射到 ProviderType.name）或自定义请求匹配器热插拔扩展协议与覆盖默认适配器。
class ChatProtocolRegistry {
    private val seq = AtomicLong(0L)
    private val byProtocolId = ConcurrentHashMap<String, ChatStreamFormat>()
    private val matchers = CopyOnWriteArrayList<MatcherEntry>()

    private data class MatcherEntry(
        val token: Long,
        val id: String,
        val priority: Int,
        val predicate: (ChatStreamRequest) -> Boolean,
        val format: ChatStreamFormat,
    )

    fun register(protocolId: String, format: ChatStreamFormat): HarnessDisposable {
        val key = protocolId.trim()
        val previous = byProtocolId.put(key, format)
        return HarnessDisposable {
            if (previous != null) {
                byProtocolId.replace(key, format, previous)
            } else {
                byProtocolId.remove(key, format)
            }
        }
    }

    fun register(type: ProviderType, format: ChatStreamFormat): HarnessDisposable =
        register(type.name, format)

    fun registerMatcher(
        id: String,
        priority: Int = 100,
        predicate: (ChatStreamRequest) -> Boolean,
        format: ChatStreamFormat,
    ): HarnessDisposable {
        val entry = MatcherEntry(seq.incrementAndGet(), id, priority, predicate, format)
        matchers.removeIf { it.id == id }
        matchers.add(entry)
        return HarnessDisposable { matchers.remove(entry) }
    }

    fun resolve(request: ChatStreamRequest): ChatStreamFormat {
        val matched = matchers.asSequence()
            .sortedWith(compareBy<MatcherEntry> { it.priority }.thenBy { it.token })
            .firstOrNull { it.predicate(request) }
        if (matched != null) return matched.format
        return byProtocolId[request.provider.type.name]
            ?: error("未注册的聊天协议适配器：${request.provider.type.name}")
    }

    fun find(protocolId: String): ChatStreamFormat? = byProtocolId[protocolId.trim()]

    companion object {
        fun withBuiltins(): ChatProtocolRegistry = ChatProtocolRegistry().apply {
            register(ProviderType.OpenAI, OpenAiStreamFormat)
            register(ProviderType.OpenAIResponses, OpenAiResponsesStreamFormat)
            register(ProviderType.Claude, ClaudeStreamFormat)
            register(ProviderType.Google, GeminiStreamFormat)
            register(ProviderType.GeminiInteractions, GeminiInteractionsStreamFormat)
        }
    }
}
