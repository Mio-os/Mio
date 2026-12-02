package com.mine.mio.core.repository

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ReplyContextBudget
import com.mine.mio.core.model.TokenUsage
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// 消息预览长度上限：message.preview 仅服务于历史列表/统计页零 JOIN 摘要，正文唯一真相在 message_part。
internal const val MESSAGE_PREVIEW_MAX_CHARS = 120

private val messageStatsJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

// 收口原 message 表 12 个统计列到单个可空 JSON 列（用户消息存 null，后续新增指标零表迁移）。
@Serializable
internal data class MessageStatsPayload(
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val cachedTokens: Int? = null,
    val lastPromptTokens: Int? = null,
    val lastCompletionTokens: Int? = null,
    val lastCachedTokens: Int? = null,
    val requestCount: Int? = null,
    val modelTimeMs: Long? = null,
    val toolTimeMs: Long? = null,
    val ttftSumMs: Long? = null,
    val ttftCount: Int? = null,
    val interrupted: Boolean = false,
)

internal data class DecodedMessageStats(
    val usage: TokenUsage? = null,
    val lastUsage: TokenUsage? = null,
    val stats: GenerationStats? = null,
)

internal fun encodeMessageStats(
    usage: TokenUsage? = null,
    lastUsage: TokenUsage? = null,
    stats: GenerationStats? = null,
    interrupted: Boolean = stats?.interrupted == true,
): String? {
    if (usage == null && lastUsage == null && stats == null && !interrupted) return null
    val payload = MessageStatsPayload(
        promptTokens = usage?.promptTokens,
        completionTokens = usage?.completionTokens,
        cachedTokens = usage?.cachedTokens,
        lastPromptTokens = lastUsage?.promptTokens,
        lastCompletionTokens = lastUsage?.completionTokens,
        lastCachedTokens = lastUsage?.cachedTokens,
        requestCount = stats?.requestCount,
        modelTimeMs = stats?.modelTimeMs,
        toolTimeMs = stats?.toolTimeMs,
        ttftSumMs = stats?.ttftSumMs,
        ttftCount = stats?.ttftCount,
        interrupted = interrupted,
    )
    return messageStatsJson.encodeToString(payload)
}

internal fun decodeMessageStatsPayload(raw: String?): MessageStatsPayload? {
    if (raw.isNullOrBlank()) return null
    return runCatching { messageStatsJson.decodeFromString<MessageStatsPayload>(raw) }.getOrNull()
}

internal fun decodeMessageStats(
    raw: String?,
    contextBudget: ReplyContextBudget? = null,
): DecodedMessageStats {
    val payload = decodeMessageStatsPayload(raw)
    if (payload == null) {
        val stats = contextBudget?.let { GenerationStats(contextBudget = it) }
        return DecodedMessageStats(stats = stats)
    }
    val usage = if (payload.promptTokens == null && payload.completionTokens == null && payload.cachedTokens == null) {
        null
    } else {
        TokenUsage(
            promptTokens = payload.promptTokens ?: 0,
            cachedTokens = payload.cachedTokens ?: 0,
            completionTokens = payload.completionTokens ?: 0,
        )
    }
    val lastUsage = if (payload.lastPromptTokens == null && payload.lastCompletionTokens == null && payload.lastCachedTokens == null) {
        null
    } else {
        TokenUsage(
            promptTokens = payload.lastPromptTokens ?: 0,
            cachedTokens = payload.lastCachedTokens ?: 0,
            completionTokens = payload.lastCompletionTokens ?: 0,
        )
    }
    val stats = if (
        payload.requestCount == null &&
        payload.modelTimeMs == null &&
        !payload.interrupted &&
        contextBudget == null
    ) {
        null
    } else {
        GenerationStats(
            requestCount = payload.requestCount ?: 0,
            modelTimeMs = payload.modelTimeMs ?: 0L,
            toolTimeMs = payload.toolTimeMs ?: 0L,
            ttftSumMs = payload.ttftSumMs ?: 0L,
            ttftCount = payload.ttftCount ?: 0,
            interrupted = payload.interrupted,
            contextBudget = contextBudget,
        )
    }
    return DecodedMessageStats(usage = usage, lastUsage = lastUsage, stats = stats)
}

internal fun List<ChatMessagePart>.previewText(): String =
    asSequence()
        .mapNotNull { part ->
            when (part) {
                is ChatMessagePart.Text -> part.content
                is ChatMessagePart.Summary -> part.content
                else -> null
            }
        }
        .filter { it.isNotBlank() }
        .joinToString("\n")
        .take(MESSAGE_PREVIEW_MAX_CHARS)

internal fun String.toPreview(): String = take(MESSAGE_PREVIEW_MAX_CHARS)
