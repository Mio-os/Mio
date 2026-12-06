package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import com.mine.mio.core.contentui.ContentState
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.contentui.render.rememberMarkdownContent
import com.mine.mio.feature.chat.message.ReadPart
import com.mine.mio.feature.chat.pipeline.contentDocumentKey
import com.mine.mio.feature.chat.pipeline.PartKey
import java.util.UUID

internal val LocalContentDocumentKey = compositionLocalOf<String?> { null }

/** Chat supplies identity; the public session owns preparation, cache hits and every commit. */
@Composable
internal fun rememberChatMarkdownContent(
    content: String,
    latex: Boolean,
    streaming: Boolean,
    part: ReadPart?,
    prepared: MarkdownArtifact?,
): ContentState<MarkdownArtifact> {
    if (!streaming && prepared?.sourceText == content) MarkdownParseCache.put(content, latex, prepared)
    val provided = LocalContentDocumentKey.current
    val key = remember(provided, part.takeIf { provided == null }) {
        provided ?: part?.let { contentDocumentKey(it.message, PartKey.Body(it.part)) } ?: UUID.randomUUID().toString()
    }
    return rememberMarkdownContent(content, key, latex, streaming)
}
