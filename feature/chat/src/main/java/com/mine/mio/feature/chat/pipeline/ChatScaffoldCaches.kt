package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.domain.session.HistoryPage
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.LruMap

internal const val CHAT_TRIM_MEMORY_UI_HIDDEN = 20
internal const val CHAT_TRIM_MEMORY_BACKGROUND = 40

internal fun estimateMessagePartsBytes(parts: List<ChatMessagePart>): Long {
    var bytes = 64L
    for (part in parts) {
        bytes += when (part) {
            is ChatMessagePart.Text -> 64L + part.content.length * 2L
            is ChatMessagePart.Thinking -> 64L + part.content.length * 2L
            is ChatMessagePart.Summary -> 96L + part.content.length * 2L
            is ChatMessagePart.Tool -> 128L + (part.name.length + part.content.length + part.arguments.length) * 2L
            is ChatMessagePart.Image -> 96L + part.url.length * 2L
            is ChatMessagePart.Document -> 96L + (part.url.length + part.fileName.length) * 2L
            is ChatMessagePart.Deliverable -> 96L + (part.path.length + part.description.length) * 2L
            else -> 160L
        }
    }
    return bytes
}

internal fun estimateMessageBytes(msg: ChatMessage): Long =
    192L + estimateMessagePartsBytes(msg.parts)

internal fun estimateMessagesBytes(
    messages: List<ChatMessage>,
    versions: Map<String, List<String>>,
): Long {
    var bytes = 256L + versions.size * 64L
    for (i in messages.indices) {
        bytes += estimateMessageBytes(messages[i])
    }
    return bytes
}

internal fun estimateCachedContentBytes(content: CachedContent): Long =
    512L + estimateMessagesBytes(content.messages, content.versions)

/**
 * 增量估算 `CachedContent` 字节权重：流式吐字期间前缀消息对象引用全部不变，
 * 仅对引用发生变化的尾条/新增条重算 parts 字节数，将主线程写入开销从 O(M·P) 压到 O(M 指针判等 + ΔP)。
 */
internal fun estimateCachedContentIncrementalBytes(
    prev: CachedContent,
    prevWeightBytes: Long,
    next: CachedContent,
): Long {
    var bytes = prevWeightBytes + (next.versions.size - prev.versions.size) * 64L
    val prevMsgs = prev.messages
    val nextMsgs = next.messages
    val shared = minOf(prevMsgs.size, nextMsgs.size)
    for (i in 0 until shared) {
        val oldMsg = prevMsgs[i]
        val newMsg = nextMsgs[i]
        if (oldMsg !== newMsg) {
            bytes += estimateMessageBytes(newMsg) - estimateMessageBytes(oldMsg)
        }
    }
    for (i in shared until prevMsgs.size) {
        bytes -= estimateMessageBytes(prevMsgs[i])
    }
    for (i in shared until nextMsgs.size) {
        bytes += estimateMessageBytes(nextMsgs[i])
    }
    return bytes.coerceAtLeast(512L)
}

internal fun estimatePreparedChatContentBytes(content: PreparedChatContent): Long {
    // 预处理结果同时持有定稿/换肤分片与 MarkdownArtifact 引用，估算取原文 3x 权重以控制重型会话堆占用。
    var bytes = 1024L + estimateMessagesBytes(content.messages, content.versions) +
        content.sentImageSizes.size * 64L + content.lookedUpImageRefs.size * 48L
    for (body in content.bodies.values) {
        bytes += 384L + estimateMessagePartsBytes(body.parts) * 2L
    }
    return bytes
}

/**
 * 仅计算 `published` 相对 `settled` 新增/覆写的增量字节数：
 * 流式吐字期 `0..N-2` 与 `settled` 完全共享同一批 `ChatMessage` / `PreparedMessage` 堆对象，
 * 只统计新增或替换的尾条，杜绝双倍虚报体积提前驱逐热后台会话。
 */
internal fun estimatePreparedChatContentDeltaBytes(
    settled: PreparedChatContent,
    published: PreparedChatContent,
): Long {
    if (published === settled) return 0L
    var bytes = 256L
    val baseMsgs = settled.messages
    val pubMsgs = published.messages
    val shared = minOf(baseMsgs.size, pubMsgs.size)
    for (i in 0 until shared) {
        if (pubMsgs[i] !== baseMsgs[i]) {
            bytes += estimateMessageBytes(pubMsgs[i])
        }
    }
    for (i in shared until pubMsgs.size) {
        bytes += estimateMessageBytes(pubMsgs[i])
    }
    val baseBodies = settled.bodies
    for ((id, body) in published.bodies) {
        if (baseBodies[id] !== body) {
            bytes += 384L + estimateMessagePartsBytes(body.parts) * 2L
        }
    }
    return bytes
}

internal fun estimateHistoryPageBytes(page: HistoryPage): Long =
    512L + page.rows.size * 384L + page.runs.size * 256L

/**
 * 聊天主体转场快照缓存容器（上提至进程级 `ChatGenerationHost`，严禁放在随 Nav3 压栈销毁的 `remember` 内）：
 * - 在聊天 ↔ 工具 ↔ 设置等页面往返期间完整保活，消除返回会话时的冷重建与切屏卡顿；
 * - 强制字节权重预算（默认 8 MiB 内容 / 4 MiB 历史）并响应 `TRIM_MEMORY_BACKGROUND`，
 *   短时切应用（`UI_HIDDEN`）保留文本热缓存避免回 App 立刻冷重载；
 * - 切节点时随 `ChatSessionManager.resetForBackendSwitch` 统一清场，零跨节点串味。
 */
internal class ChatScaffoldCaches(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxContentBytes: Long = DEFAULT_MAX_CONTENT_BYTES,
    maxHistoryBytes: Long = DEFAULT_MAX_HISTORY_BYTES,
    private val onClear: () -> Unit = {},
) {
    val contentCache = LruMap<String, CachedContent>(
        maxEntries = maxEntries,
        maxWeightBytes = maxContentBytes,
        weigh = { _, value -> estimateCachedContentBytes(value) },
    )
    val historyCache = LruMap<String, HistoryPage>(
        maxEntries = maxEntries,
        maxWeightBytes = maxHistoryBytes,
        weigh = { _, value -> estimateHistoryPageBytes(value) },
    )

    fun putContent(key: String, next: CachedContent) {
        val prev = contentCache[key]
        val prevWeight = if (prev != null) contentCache.weightOf(key) else null
        val weight = if (prev != null && prevWeight != null) {
            estimateCachedContentIncrementalBytes(prev, prevWeight, next)
        } else {
            estimateCachedContentBytes(next)
        }
        contentCache.putWithWeight(key, next, weight)
    }

    fun onTrimMemory(level: Int, activeSessionKey: String? = null) {
        when {
            level >= CHAT_TRIM_MEMORY_BACKGROUND -> {
                contentCache.retainOnly(activeSessionKey)
                historyCache.clear()
            }
        }
    }

    fun clear() {
        contentCache.clear()
        historyCache.clear()
        onClear()
    }

    private companion object {
        const val DEFAULT_MAX_ENTRIES = 12
        const val DEFAULT_MAX_CONTENT_BYTES = 8L * 1024 * 1024
        const val DEFAULT_MAX_HISTORY_BYTES = 4L * 1024 * 1024
    }
}
