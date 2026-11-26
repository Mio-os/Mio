package com.mine.mio.feature.chat.message.run

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import kotlinx.coroutines.channels.Channel

internal data class RunCompileRequest(
    val live: Map<DocumentId, Pair<String, SourceStamp>>,
    val pendingStatic: List<Pair<DocumentId, String>>,
    val activeDocIds: Set<DocumentId>,
)

/**
 * 单消费者非取消后台文档编译管线：
 * - 用 CONFLATED Channel 接收最新请求，绝不因新 chunk 到达而取消正在进行的增量编译；
 * - 后台编译器实例由本协程独占，彻底消除主线程与后台线程无锁共用 ChatDocumentCompiler 的竞态；
 * - 提交前按 chainEpoch + 前缀单调性校验，绝不回退覆盖已上屏的更长文档。
 */
internal class RunDocumentPipeline(
    private val projector: ChatPresentationProjector,
    private val options: DisplayOptions,
) {
    private val requests = Channel<RunCompileRequest>(Channel.CONFLATED)
    private val bgCompilers = HashMap<DocumentId, ChatDocumentCompiler>()
    private val committed = HashMap<DocumentId, ChatDocument>()
    @Volatile private var latest: RunCompileRequest? = null

    var snapshot by mutableStateOf<Map<DocumentId, ChatDocument>>(emptyMap())
        private set

    fun submit(request: RunCompileRequest) {
        if (request == latest) return
        latest = request
        requests.trySend(request)
    }

    suspend fun consume() {
        for (req in requests) {
            val active = latest?.activeDocIds ?: req.activeDocIds
            if (committed.keys.retainAll(active)) publishSnapshot()
            bgCompilers.keys.retainAll(latest?.live?.keys.orEmpty())

            // 1) 优先推进流式文档（永不因新 chunk 取消正在跑的合法前缀编译）
            for ((docId, payload) in req.live) {
                val (text, stamp) = payload
                if (text.isEmpty()) continue
                val existing = committed[docId]
                if (existing != null && existing.s1Source == text && existing.stamp == stamp && existing.options == options) {
                    continue
                }
                val doc = projector.getCachedForRequest(docId, stamp, text, options)
                    ?: projector.compileIncremental(
                        bgCompilers.getOrPut(docId) { ChatDocumentCompiler() },
                        docId, stamp, options, text,
                    )
                val target = latest?.live?.get(docId) ?: continue
                if (target.second.chainEpoch != doc.stamp.chainEpoch || !target.first.startsWith(doc.s1Source)) continue
                val cur = committed[docId]
                if (cur != null && cur.stamp.chainEpoch == doc.stamp.chainEpoch &&
                    (cur.s1Source.length > doc.s1Source.length ||
                        (cur.s1Source.length == doc.s1Source.length && cur.stamp.revision > doc.stamp.revision))
                ) continue
                committed[docId] = doc
                publishSnapshot()
            }

            // 2) 长静态文档从尾到头编译（视口优先）
            for ((docId, text) in req.pendingStatic.asReversed()) {
                val cur = committed[docId]
                if (cur != null && cur.s1Source == text && cur.stamp.completionMode == CompletionMode.TERMINAL &&
                    cur.options == options
                ) continue
                val doc = projector.prepareDocument(docId, text, options)
                val stillActive = latest?.activeDocIds?.contains(docId) == true
                if (!stillActive) continue
                committed[docId] = doc
                publishSnapshot()
            }
        }
    }

    private fun publishSnapshot() {
        snapshot = committed.toMap()
    }
}

internal fun pickNewerDoc(a: ChatDocument?, b: ChatDocument?): ChatDocument? {
    if (a == null) return b
    if (b == null) return a
    return when {
        a.s1Source.length > b.s1Source.length -> a
        b.s1Source.length > a.s1Source.length -> b
        a.stamp.completionMode == CompletionMode.TERMINAL && b.stamp.completionMode != CompletionMode.TERMINAL -> a
        b.stamp.completionMode == CompletionMode.TERMINAL && a.stamp.completionMode != CompletionMode.TERMINAL -> b
        a.stamp.revision >= b.stamp.revision -> a
        else -> b
    }
}

internal fun ChatDocument.isValidForLive(releasedText: String, stamp: SourceStamp, options: DisplayOptions): Boolean =
    this.options == options &&
        this.stamp.chainEpoch == stamp.chainEpoch &&
        releasedText.startsWith(this.s1Source)
