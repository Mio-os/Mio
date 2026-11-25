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

// 历史列表首绑读缓存，未命中时后台解析；流式中间稿不回写共享 LRU，收尾定稿原位转正入库防闪烁。
@Composable
internal fun rememberMarkdownArtifact(
    content: String,
    latex: Boolean,
    streaming: Boolean,
    parseInBackground: Boolean,
    finishing: Boolean,
    part: ReadPart?,
): MarkdownArtifact? {
    val previous = remember(part, latex) { PresentedStreamArtifact(latex) }
    if (!streaming) {
        val settled = remember(previous, content) {
            previous.get(content)?.also { MarkdownParseCache.put(content, latex, it) }
        }
        if (!parseInBackground) return remember(content, latex) {
            settled ?: parseToArtifactCached(content, latex)
        }
        var cached by remember(content, latex) { mutableStateOf(settled ?: MarkdownParseCache.get(content, latex)) }
        LaunchedEffect(content, latex) {
            if (cached == null) cached = loadMarkdownArtifact(content, latex)
        }
        return cached
    }
    var loaded by remember(previous) {
        val initial = previous.get(content) ?: if (parseInBackground) {
            MarkdownParseCache.get(content, latex)
        } else {
            parseToArtifactCached(content, latex, cacheResult = false)
        }
        mutableStateOf(initial?.also { previous.set(content, it) })
    }
    if (part != null) DisposableEffect(previous) {
        previous.mount(part)
        onDispose { previous.unmount(part) }
    }
    val latestContent by rememberUpdatedState(content)
    LaunchedEffect(previous, finishing) {
        if (finishing) return@LaunchedEffect
        snapshotFlow { latestContent }.conflate().collect { text ->
            loaded = previous.get(text) ?: loadMarkdownArtifact(text, latex, cacheResult = false)
                .also { previous.set(text, it) }
        }
    }
    return loaded
}
