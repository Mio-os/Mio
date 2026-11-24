package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.mine.mio.feature.chat.message.ReadPart
import kotlinx.coroutines.flow.conflate

internal data class DisplayedMarkdown(val source: String, val artifact: MarkdownArtifact)

// The source travels with the parse: a new input cannot acknowledge an older background result.
@Composable
internal fun rememberMarkdownArtifact(
    content: String,
    latex: Boolean,
    streaming: Boolean,
    parseInBackground: Boolean,
    finishing: Boolean,
    part: ReadPart?,
): DisplayedMarkdown? {
    val previous = remember(part, latex) { PresentedStreamArtifact(latex) }
    if (!streaming) {
        val settled = remember(previous, content) {
            previous.get(content)?.also { MarkdownParseCache.put(content, latex, it) }
        }
        if (!parseInBackground) return remember(content, latex) {
            DisplayedMarkdown(content, settled ?: parseToArtifactCached(content, latex))
        }
        var cached by remember(content, latex) { mutableStateOf(settled ?: MarkdownParseCache.get(content, latex)) }
        LaunchedEffect(content, latex) {
            if (cached == null) cached = loadMarkdownArtifact(content, latex)
        }
        return cached?.let { DisplayedMarkdown(content, it) }
    }
    var loaded by remember(previous) {
        val initial = previous.get(content) ?: if (parseInBackground) {
            MarkdownParseCache.get(content, latex)
        } else {
            parseToArtifactCached(content, latex, cacheResult = false)
        }
        mutableStateOf(initial?.also { previous.set(content, it) }?.let { DisplayedMarkdown(content, it) })
    }
    if (part != null) DisposableEffect(previous) {
        previous.mount(part)
        onDispose { previous.unmount(part) }
    }
    val latestContent by rememberUpdatedState(content)
    LaunchedEffect(previous, finishing) {
        if (finishing) return@LaunchedEffect
        snapshotFlow { latestContent }.conflate().collect { text ->
            val parsed = previous.get(text) ?: loadMarkdownArtifact(text, latex, cacheResult = false)
                .also { previous.set(text, it) }
            loaded = DisplayedMarkdown(text, parsed)
        }
    }
    return loaded
}
