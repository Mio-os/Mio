package com.mine.mio.core.contentui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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

/** The retained document prepares values; each ContentSession alone owns its reader's commit eligibility. */
interface TerminalMarkdownSource {
    fun prepareTerminalIfCurrent(content: String, latex: Boolean): MarkdownArtifact?
}

internal class MarkdownContentCompiler(
    private val latex: Boolean,
    @Suppress("UNUSED_PARAMETER") eagerFirst: Boolean = false,
) : ContentCompiler<MarkdownArtifact>, TerminalMarkdownSource {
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

    override fun prepareTerminalIfCurrent(content: String, latex: Boolean): MarkdownArtifact? {
        // A UI cache lookup must never wait for a background parse holding this compiler.
        if (!compileLock.tryLock()) return null
        try {
            if (holdTrailingHalfTag(content) != content) return null
            val previous = lastCompilation?.first?.takeIf { it.input.text == content && this.latex == latex } ?: return null
            return compile(previous.copy(input = previous.input.copy(sourceFinished = true)))
        } finally { compileLock.unlock() }
    }

    private fun compile(request: ContentRequest): MarkdownArtifact = compileLock.withLock {
        val prevReq = lastCompilation?.first
        val monotonicVerified = prevReq != null &&
            prevReq.epoch == request.epoch &&
            prevReq.input.documentKey == request.input.documentKey &&
            request.input.text.length >= prevReq.input.text.length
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

@Composable
fun rememberMarkdownContent(
    content: String,
    documentKey: String,
    latex: Boolean,
    streaming: Boolean,
    attachTerminalSource: ((TerminalMarkdownSource) -> AutoCloseable)? = null,
): ContentState<MarkdownArtifact> {
    val compiler = remember(documentKey, latex) { MarkdownDocumentOwners.get(documentKey, latex) }
    DisposableEffect(compiler, streaming) {
        val lease = if (streaming) attachTerminalSource?.invoke(compiler) else null
        onDispose { lease?.close() }
    }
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
