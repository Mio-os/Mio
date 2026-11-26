package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.document.SourceStamp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

// 统一文档呈现投影器（Step 3-B 唯一所有者）：
// 1) 共享不可变终态 ChatDocument LRU 缓存（按字符总量与条数双重上界淘汰；流式中间稿绝不写入共享缓存）；
// 2) 每文档串行增量编译（Dispatchers.Default.limitedParallelism(2) 有界并行，同源并发合并）；
// 3) 接替 MarkdownPreheat 的开场白同步等待准备与历史窗口异步准备；
// 4) 统一将实时/终稿/冷历史消息投影为扁平 ChatRow（稳定 RowKey + SurfaceRole 归组修饰）。
internal class ChatPresentationProjector(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(2),
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxCachedChars: Int = DEFAULT_MAX_CACHED_CHARS,
) {
    private data class StableDocKey(val options: DisplayOptions, val s1Source: String)

    private val cacheLock = Any()
    private val stableCache = LinkedHashMap<StableDocKey, ChatDocument>(64, 0.75f, true)
    private var totalCachedChars = 0

    private val compileLocks = Array(32) { Mutex() }
    private val revisionSeq = AtomicLong(1L)
    private val preheatScope = CoroutineScope(SupervisorJob() + dispatcher)
    private val ownership = PresentationOwnership()

    fun cursorFor(consumerKey: ConsumerKey, initialRevealed: Int = 0, sourceKey: Any = ""): PresentationCursor =
        ownership.cursor(consumerKey, sourceKey, initialRevealed)

    fun releaseCursor(consumerKey: ConsumerKey, sourceKey: Any) = ownership.releaseCursor(consumerKey, sourceKey)
    fun releaseConsumer(consumerKey: ConsumerKey) = ownership.release(consumerKey)

    // 主线程 O(1) 同步命中查询（仅命中已稳定的不可变终态产物；指定 id/stamp 时按本次请求身份包装，不泄漏别条消息身份）。
    fun getCached(s1Source: String, options: DisplayOptions): ChatDocument? {
        val key = StableDocKey(options, s1Source)
        return synchronized(cacheLock) { stableCache[key] }
    }

    // 按本次请求身份包装共享稳定缓存；仅 TERMINAL 模式允许直接语义复用，绝不把 TERMINAL 冒标为 STREAMING_REPAIR。
    fun getCachedForRequest(
        id: DocumentId,
        stamp: SourceStamp,
        s1Source: String,
        options: DisplayOptions,
    ): ChatDocument? {
        if (stamp.completionMode != CompletionMode.TERMINAL) return null
        return getCached(s1Source, options)?.copy(id = id, stamp = stamp)
    }

    // 准备单篇终态规范文档（供冷历史、开场白同步等待与整篇选择复制共用；命中共享语义后恒按本次请求 id/stamp 包装）。
    suspend fun prepareDocument(
        id: DocumentId,
        s1Source: String,
        options: DisplayOptions,
    ): ChatDocument {
        val key = StableDocKey(options, s1Source)
        val stamp = SourceStamp(chainEpoch = 0L, revision = revisionSeq.incrementAndGet(), completionMode = CompletionMode.TERMINAL)
        synchronized(cacheLock) { stableCache[key] }?.let { return it.copy(id = id, stamp = stamp) }
        return withContext(dispatcher) {
            val lock = compileLocks[(key.hashCode() and Int.MAX_VALUE) % compileLocks.size]
            lock.withLock {
                synchronized(cacheLock) { stableCache[key] }?.let { return@withLock it.copy(id = id, stamp = stamp) }
                val doc = ChatDocumentCompiler.compileCold(
                    id = id,
                    stamp = stamp,
                    options = options,
                    s1Source = s1Source,
                )
                putStable(key, doc)
                doc
            }
        }
    }

    // 接替 MarkdownPreheat.preheatNow：挂起等待一批消息（如虚拟开场白全版本）全部完成语义准备。
    suspend fun prepareMessagesNow(
        sessionId: String,
        messages: List<ChatMessage>,
        options: DisplayOptions,
    ) {
        if (!options.markdownEnabled || messages.isEmpty()) return
        for (message in messages) {
            for ((partKey, part) in PartKeyMapper.map(message.parts)) {
                if (part is ChatMessagePart.Text && part.content.isNotBlank()) {
                    prepareDocument(DocumentId(sessionId, message.id, partKey), part.content, options)
                }
            }
        }
    }

    // 接替 MarkdownPreheat.preheat：异步窗口预热（即发即忘，有界并行）。
    fun prepareMessagesAsync(
        sessionId: String,
        messages: List<ChatMessage>,
        options: DisplayOptions,
    ) {
        if (!options.markdownEnabled || messages.isEmpty()) return
        preheatScope.launch {
            prepareMessagesNow(sessionId, messages, options)
        }
    }

    // 非组合调用方的同步终态工具方法（命中共享语义缓存时恒按本次请求 id/stamp 包装，不泄漏旧身份或旧版本）。
    fun compileTerminalSync(
        compiler: ChatDocumentCompiler,
        id: DocumentId,
        stamp: SourceStamp,
        options: DisplayOptions,
        s1Source: String,
    ): ChatDocument {
        val key = StableDocKey(options, s1Source)
        synchronized(cacheLock) { stableCache[key] }?.let { return it.copy(id = id, stamp = stamp) }
        val doc = compiler.compile(id, stamp, options, s1Source)
        putStable(key, doc)
        return doc
    }

    // 流式增量编译：在 Default 有界线程池跑指定编译器会话；仅在 TERMINAL 时顺手写入共享缓存并按本次请求 id/stamp 返回。
    suspend fun compileIncremental(
        compiler: ChatDocumentCompiler,
        id: DocumentId,
        stamp: SourceStamp,
        options: DisplayOptions,
        s1Source: String,
    ): ChatDocument = withContext(dispatcher) {
        if (stamp.completionMode == CompletionMode.TERMINAL) {
            synchronized(cacheLock) { stableCache[StableDocKey(options, s1Source)] }
                ?.let { return@withContext it.copy(id = id, stamp = stamp) }
        }
        val doc = compiler.compile(id, stamp, options, s1Source)
        if (stamp.completionMode == CompletionMode.TERMINAL) {
            putStable(StableDocKey(options, s1Source), doc)
        }
        doc
    }

    private fun putStable(key: StableDocKey, doc: ChatDocument) {
        val cost = doc.s1Source.length.coerceAtLeast(64)
        synchronized(cacheLock) {
            val prev = stableCache.remove(key)
            if (prev != null) totalCachedChars -= prev.s1Source.length.coerceAtLeast(64)
            stableCache[key] = doc
            totalCachedChars += cost
            val iter = stableCache.entries.iterator()
            while ((totalCachedChars > maxCachedChars || stableCache.size > maxEntries) &&
                stableCache.size > 1 &&
                iter.hasNext()
            ) {
                val eldest = iter.next()
                iter.remove()
                totalCachedChars -= eldest.value.s1Source.length.coerceAtLeast(64)
            }
        }
    }

    fun clearForTest() {
        synchronized(cacheLock) {
            stableCache.clear()
            totalCachedChars = 0
        }
        ownership.clear()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 512
        const val DEFAULT_MAX_CACHED_CHARS = 4_000_000

        // 全局共享默认实例（供 Preview / 独立组件无 Koin 时共用；Koin single 也指向同类）。
        val Shared = ChatPresentationProjector()
    }
}
