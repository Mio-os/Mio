package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.ContentState
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.contentui.render.TerminalMarkdownSource
import com.mine.mio.core.contentui.render.rememberMarkdownContent
import com.mine.mio.feature.chat.message.ReadPart
import com.mine.mio.feature.chat.message.LocalContentDocumentKey
import com.mine.mio.feature.chat.message.contentDocumentKey
import com.mine.mio.feature.chat.message.document.PartKey
import java.util.UUID

/** Chat supplies identity; the public session owns preparation, cache hits and every commit. */
@Composable
internal fun rememberChatMarkdownContent(
    content: String,
    latex: Boolean,
    streaming: Boolean,
    parseInBackground: Boolean,
    part: ReadPart?,
    prepared: MarkdownArtifact?,
): ContentState<MarkdownArtifact> {
    if (!streaming && prepared?.sourceText == content) MarkdownParseCache.put(content, latex, prepared)
    val provided = LocalContentDocumentKey.current
    val key = remember(provided, part.takeIf { provided == null }) {
        provided ?: part?.let { contentDocumentKey(it.message, PartKey.Body(it.part)) } ?: UUID.randomUUID().toString()
    }
    return rememberMarkdownContent(content, key, latex, streaming, parseInBackground,
        attachTerminalSource = part?.let { { source -> MountedMarkdownSources.attach(key, source) } },
    )
}

/** A host lookup only: it owns no draft, revision, compiler or commit slot. */
internal object MountedMarkdownSources {
    private val mounted = mutableMapOf<String, MutableList<TerminalMarkdownSource>>()

    fun attach(part: String, source: TerminalMarkdownSource): AutoCloseable {
        synchronized(mounted) { mounted.getOrPut(part) { mutableListOf() }.add(source) }
        return AutoCloseable {
            synchronized(mounted) {
                mounted[part]?.let { list -> if (list.remove(source) && list.isEmpty()) mounted.remove(part) }
            }
        }
    }

    fun prepareFinal(key: String, text: String, latex: Boolean): MarkdownArtifact? {
        val sources = synchronized(mounted) { mounted[key]?.toList().orEmpty() }
        return sources.firstNotNullOfOrNull { it.prepareTerminalIfCurrent(text, latex) }
    }
}
