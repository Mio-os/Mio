package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.presentation.LocalTextPresentation
import com.mine.mio.feature.chat.message.presentation.TextPresentation
import kotlinx.coroutines.channels.Channel

private data class DocumentCommitState(
    val chainEpoch: Long,
    val options: DisplayOptions,
    val revision: Long,
    val revealedS1Length: Int,
    val completionMode: CompletionMode,
)

private fun canCommitDocument(
    activeChainEpoch: Long,
    activeOptions: DisplayOptions,
    currentSourceLength: Int,
    committed: DocumentCommitState?,
    incoming: DocumentCommitState,
): Boolean {
    if (incoming.chainEpoch != activeChainEpoch || incoming.options != activeOptions) return false
    if (incoming.revealedS1Length > currentSourceLength) return false
    if (committed == null || committed.chainEpoch != incoming.chainEpoch || committed.options != incoming.options) {
        return true
    }
    if (incoming.revision < committed.revision) return false
    if (incoming.revealedS1Length < committed.revealedS1Length) return false
    if (committed.completionMode == CompletionMode.TERMINAL &&
        incoming.completionMode != CompletionMode.TERMINAL &&
        incoming.revealedS1Length == committed.revealedS1Length
    ) {
        return false
    }
    return true
}

// MarkdownText 的文档投影与防饿死提交状态钩子（严格异步，零组合期同步重编译）：
// 1) 源版本 (chainEpoch, revision) 由单一 tracker 统一单调推进，不同内容即使双双命中共享缓存也获分配递增 revision；
// 2) 主线程组合期仅做 O(1) TERMINAL 语义缓存命中读取（按本次请求 DocumentId/SourceStamp 包装，绝不冒充 STREAMING_REPAIR）；
// 3) 缓存命中与异步编译产物共用唯一 committedDoc 保旧槽，未命中经单消费者 Channel.CONFLATED 在 Dispatchers.Default 串行编译。
private data class CompileRequest(
    val source: String,
    val mode: CompletionMode,
    val options: DisplayOptions,
    val epoch: Long,
    val revision: Long,
)

private class ProjectionTracker(initialOptions: DisplayOptions) {
    val compiler = ChatDocumentCompiler()
    val requests = Channel<CompileRequest>(Channel.CONFLATED)
    @Volatile var activeEpoch: Long = 1L
    @Volatile var activeOptions: DisplayOptions = initialOptions
    @Volatile var activeSourceLength: Int = 0
    var revision: Long = 0L
    var lastObservedSource: String? = null
    var lastObservedOptions: DisplayOptions = initialOptions
    var lastObservedMode: CompletionMode? = null
    var lastOwnerEpoch: Long? = null
    var lastSentRequest: CompileRequest? = null
    var committedState: DocumentCommitState? = null
}

@Composable
internal fun rememberProjectedDocument(
    content: String,
    latexEnabled: Boolean,
    htmlEnabled: Boolean,
    streaming: Boolean,
    messageId: String,
    partOrdinal: Int,
    presentation: TextPresentation? = LocalTextPresentation.current,
): ChatDocument? {
    val projector = LocalChatProjector.current
    val options = remember(latexEnabled, htmlEnabled) {
        DisplayOptions(markdownEnabled = true, latexEnabled = latexEnabled, htmlEnabled = htmlEnabled)
    }
    val docId = remember(messageId, partOrdinal) {
        DocumentId(sessionId = "", messageId = messageId, partKey = PartKey.Body(partOrdinal))
    }
    val released = presentation?.takeIf { it.releasedText == content }
    val mode = released?.payloadStamp?.completionMode ?: if (streaming) CompletionMode.STREAMING_REPAIR else CompletionMode.TERMINAL
    val tracker = remember(docId) { ProjectionTracker(options) }

    // 单一源版本所有者：追加链变更递增 epoch，任意内容/配置/模式变更单调推进 revision（缓存命中与异步编译共享同一单调版本线）。
    val ownerEpoch = released?.payloadStamp?.chainEpoch
    val stamp = remember(tracker, content, options, mode, ownerEpoch) {
        val prevSrc = tracker.lastObservedSource
        val prevOpts = tracker.lastObservedOptions
        val prevMode = tracker.lastObservedMode
        val ownerChanged = prevSrc != null && tracker.lastOwnerEpoch != ownerEpoch
        if (prevOpts != options || ownerChanged || (prevSrc != null && !content.startsWith(prevSrc))) {
            tracker.activeEpoch++
            tracker.lastObservedOptions = options
        }
        if (prevSrc != content || prevOpts != options || prevMode != mode || ownerChanged || tracker.revision == 0L) {
            tracker.revision++
        }
        tracker.lastObservedSource = content
        tracker.lastObservedMode = mode
        tracker.lastOwnerEpoch = ownerEpoch
        tracker.activeOptions = options
        tracker.activeSourceLength = content.length
        SourceStamp(tracker.activeEpoch, tracker.revision, mode)
    }

    // 仅 TERMINAL 语义允许直接复用共享稳定缓存；STREAMING_REPAIR 恒走真实流式语义编译。
    val cacheHit = remember(projector, docId, content, options, stamp) {
        if (stamp.completionMode == CompletionMode.TERMINAL) {
            projector.getCachedForRequest(docId, stamp, content, options)
        } else null
    }

    // 缓存命中与异步编译共用唯一保旧槽（绝不提前 return 绕过状态槽或工作协程）。
    var committedDoc by remember(docId) {
        if (cacheHit != null) {
            tracker.committedState = DocumentCommitState(
                stamp.chainEpoch, options, stamp.revision, cacheHit.s1Source.length, CompletionMode.TERMINAL,
            )
        }
        mutableStateOf(cacheHit)
    }

    val request = CompileRequest(content, mode, options, stamp.chainEpoch, stamp.revision)
    SideEffect {
        if (cacheHit != null) {
            val incoming = DocumentCommitState(
                stamp.chainEpoch, options, stamp.revision, cacheHit.s1Source.length, CompletionMode.TERMINAL,
            )
            if (committedDoc !== cacheHit) {
                committedDoc = cacheHit
            }
            tracker.committedState = incoming
            tracker.lastSentRequest = request
        } else {
            val existing = tracker.committedState
            val alreadySatisfied = existing != null &&
                existing.chainEpoch == request.epoch &&
                existing.options == request.options &&
                existing.revealedS1Length == request.source.length &&
                existing.completionMode == request.mode &&
                (request.mode != CompletionMode.TERMINAL || projector.getCached(request.source, request.options) != null)
            if (!alreadySatisfied && tracker.lastSentRequest != request) {
                tracker.lastSentRequest = request
                tracker.requests.trySend(request)
            }
        }
    }

    LaunchedEffect(docId, projector) {
        for (req in tracker.requests) {
            val existing = tracker.committedState
            if (existing != null &&
                existing.chainEpoch == req.epoch &&
                existing.options == req.options &&
                existing.revealedS1Length == req.source.length &&
                existing.completionMode == req.mode &&
                (req.mode != CompletionMode.TERMINAL || projector.getCached(req.source, req.options) != null)
            ) continue
            val compiled = projector.compileIncremental(
                compiler = tracker.compiler,
                id = docId,
                stamp = SourceStamp(req.epoch, req.revision, req.mode),
                options = req.options,
                s1Source = req.source,
            )
            val incoming = DocumentCommitState(req.epoch, req.options, req.revision, req.source.length, req.mode)
            if (canCommitDocument(
                    activeChainEpoch = tracker.activeEpoch,
                    activeOptions = tracker.activeOptions,
                    currentSourceLength = tracker.activeSourceLength,
                    committed = tracker.committedState,
                    incoming = incoming,
                )
            ) {
                tracker.committedState = incoming
                committedDoc = compiled
            }
        }
    }
    return cacheHit ?: committedDoc
}
