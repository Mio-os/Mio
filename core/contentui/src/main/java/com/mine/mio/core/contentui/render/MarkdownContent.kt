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
import kotlinx.coroutines.withContext
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** One compiler per document display; ContentSession alone owns commit eligibility. */
interface TerminalMarkdownSource {
    fun prepareTerminalIfCurrent(content: String, latex: Boolean): MarkdownArtifact?
}

internal class MarkdownContentCompiler(
    private val latex: Boolean,
    private val eagerFirst: Boolean,
) : ContentCompiler<MarkdownArtifact>, TerminalMarkdownSource {
    private val compiler = ChatDocumentCompiler()
    private val compileLock = ReentrantLock()
    private var first = true
    private var lastCompilation: Pair<ContentRequest, MarkdownArtifact>? = null

    override fun cached(request: ContentRequest): MarkdownArtifact? {
        val initial = first
        first = false
        // Terminal cache entries never stand in for streaming repair results.
        if (request.input.sourceFinished) {
            MarkdownParseCache.get(request.input.text, latex)?.let { return it }
            prepareTerminalIfCurrent(request.input.text, latex)?.let { return it }
        }
        // Preserve the host's existing first-snapshot policy; a size heuristic must not replay restoration.
        return if (initial && eagerFirst) compile(request) else null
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
        compileStreamingArtifact(
            compiler = compiler,
            content = request.input.text,
            latex = latex,
            revision = request.revision,
            terminal = request.input.sourceFinished,
            documentKey = request.input.documentKey,
            epoch = request.epoch,
            reuse = lastCompilation?.second,
        ).also {
            lastCompilation = request to it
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
    parseInBackground: Boolean,
    attachTerminalSource: ((TerminalMarkdownSource) -> AutoCloseable)? = null,
): ContentState<MarkdownArtifact> {
    val compiler = remember(documentKey, latex) { MarkdownContentCompiler(latex, eagerFirst = !parseInBackground) }
    DisposableEffect(compiler, streaming) {
        val lease = if (streaming) attachTerminalSource?.invoke(compiler) else null
        onDispose { lease?.close() }
    }
    return rememberContentState(
        input = ContentInput(documentKey, content, sourceFinished = !streaming, configurationKey = "latex:$latex"),
        compiler = compiler,
        ownerKey = documentKey,
    )
}
