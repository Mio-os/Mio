package com.mine.mio.core.contentui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mine.mio.core.contentui.ContentCompiler
import com.mine.mio.core.contentui.ContentInput
import com.mine.mio.core.contentui.ContentRequest
import com.mine.mio.core.contentui.ContentState
import com.mine.mio.core.contentui.rememberContentState
import com.mine.mio.core.contentui.document.ChatDocumentCompiler
import com.mine.mio.core.contentui.document.holdTrailingHalfTag
import com.mine.mio.core.model.MonotonicTextStamps
import kotlinx.coroutines.withContext
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal class MarkdownContentCompiler(
    private val latex: Boolean,
) : ContentCompiler<MarkdownArtifact> {
    private val compiler = ChatDocumentCompiler()
    private val compileLock = ReentrantLock()
    private var revision = 0L
    internal var onPrepared: (() -> Unit)? = null
    @Volatile internal var retainedBytes = 0L
        private set
    @Volatile
    private var lastCompilation: Pair<ContentRequest, MarkdownArtifact>? = null

    override fun cached(request: ContentRequest): MarkdownArtifact? {
        lastCompilation?.takeIf {
            it.first.input.documentKey == request.input.documentKey &&
                it.first.input.sourceFinished == request.input.sourceFinished &&
                (it.first.input.text === request.input.text ||
                    (it.first.input.text.length == request.input.text.length && it.first.input.text == request.input.text))
        }?.let { return it.second }
        // Terminal cache entries never stand in for streaming repair results.
        if (request.input.sourceFinished) {
            prepareTerminalIfCurrent(request.input.text, latex)?.let { return it }
            MarkdownParseCache.get(request.input.text, latex)?.let { return it }
        }
        return null // A cache lookup never parses a cold snapshot on the composition thread.
    }

    override suspend fun prepare(request: ContentRequest): MarkdownArtifact =
        withContext(MarkdownDispatcher) { compile(request) }

    fun prepareTerminalIfCurrent(content: String, latex: Boolean): MarkdownArtifact? {
        // A UI cache lookup must never wait for a background parse holding this compiler.
        if (!compileLock.tryLock()) return null
        try {
            if (holdTrailingHalfTag(content) != content) return null
            val previous = lastCompilation?.first?.takeIf {
                !it.input.sourceFinished && it.input.text == content && this.latex == latex
            } ?: return null
            return compile(previous.copy(input = previous.input.copy(sourceFinished = true)))
        } finally { compileLock.unlock() }
    }

    private fun compile(request: ContentRequest): MarkdownArtifact = compileLock.withLock {
        val prevReq = lastCompilation?.first
        if (prevReq != null &&
            prevReq.input.documentKey == request.input.documentKey &&
            prevReq.input.sourceFinished == request.input.sourceFinished &&
            (prevReq.input.text === request.input.text ||
                (prevReq.input.text.length == request.input.text.length && prevReq.input.text == request.input.text))
        ) {
            return lastCompilation!!.second
        }
        val sameVerifiedAppendChain = prevReq != null &&
            request.input.appendChainId != 0L &&
            request.input.appendChainId == prevReq.input.appendChainId &&
            request.input.appendVersion >= prevReq.input.appendVersion
        val monotonicVerified = prevReq != null &&
            prevReq.epoch == request.epoch &&
            prevReq.input.documentKey == request.input.documentKey &&
            request.input.text.length >= prevReq.input.text.length &&
            sameVerifiedAppendChain
        compileStreamingArtifact(
            compiler = compiler,
            content = request.input.text,
            latex = latex,
            revision = ++revision,
            terminal = request.input.sourceFinished,
            documentKey = request.input.documentKey,
            epoch = request.epoch,
            reuse = lastCompilation?.second,
            monotonicAppendVerified = monotonicVerified,
        ).also {
            lastCompilation = request to it
            retainedBytes = request.input.text.length * 16L + it.stableBlocks.sumOf { block -> block.signature.length * 2L + 128L }
            onPrepared?.invoke()
            if (request.input.sourceFinished) MarkdownParseCache.put(request.input.text, latex, it)
        }
    }
}

fun prepareTerminalMarkdownIfCurrent(
    documentKey: String,
    content: String,
    latex: Boolean,
): MarkdownArtifact? = MarkdownDocumentOwners.prepareTerminalIfCurrent(documentKey, content, latex)

/** 纯 Kotlin 增量流式 Markdown 编译入口（供 ViewModel / Pipeline 在 UI 之外编译在飞正文，绝不写 MarkdownParseCache）。 */
suspend fun prepareStreamingMarkdownArtifact(
    documentKey: String,
    content: String,
    latex: Boolean,
    epoch: Long = 0L,
): MarkdownArtifact {
    val compiler = MarkdownDocumentOwners.get(documentKey, latex)
    val stamp = MonotonicTextStamps.lookup(content)
    val request = ContentRequest(
        input = ContentInput(
            documentKey = documentKey,
            text = content,
            sourceFinished = false,
            configurationKey = "latex:$latex",
            appendChainId = stamp?.chainId ?: 0L,
            appendVersion = stamp?.version ?: 0L,
        ),
        epoch = epoch,
        revision = stamp?.version ?: 0L,
    )
    return compiler.cached(request) ?: compiler.prepare(request)
}

@Composable
fun rememberMarkdownContent(
    content: String,
    documentKey: String,
    latex: Boolean,
    streaming: Boolean,
): ContentState<MarkdownArtifact> {
    val compiler = remember(documentKey, latex) { MarkdownDocumentOwners.get(documentKey, latex) }
    val stamp = MonotonicTextStamps.lookup(content)
    return rememberContentState(
        input = ContentInput(
            documentKey = documentKey,
            text = content,
            sourceFinished = !streaming,
            configurationKey = "latex:$latex",
            appendChainId = stamp?.chainId ?: 0L,
            appendVersion = stamp?.version ?: 0L,
        ),
        compiler = compiler,
        ownerKey = documentKey,
    )
}
