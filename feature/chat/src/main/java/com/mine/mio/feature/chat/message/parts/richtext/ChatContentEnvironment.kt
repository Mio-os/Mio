package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.render.ContentComponents
import com.mine.mio.core.contentui.render.ContentInteraction
import com.mine.mio.core.contentui.render.LocalContentComponents
import com.mine.mio.core.contentui.render.LocalContentInteraction
import com.mine.mio.core.contentui.render.MarkdownCodeSource
import com.mine.mio.core.contentui.render.MarkdownImageBlock
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.feature.chat.message.LocalReadOrdinal
import com.mine.mio.feature.chat.message.ReadingOnEntry
import com.mine.mio.feature.chat.message.rememberReadExpansion
import com.mine.mio.feature.chat.message.restoredExpansion
import dev.chrisbanes.haze.HazeState

/** Only chat policies live here. Parsing, controls and geometry remain in the shared layer. */
@Composable
internal fun ChatContentEnvironment(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalContentComponents provides ChatComponents,
        LocalContentInteraction provides ChatInteraction,
        content = content,
    )
}

private object ChatComponents : ContentComponents {
    @Composable
    override fun CodeFence(block: DocumentBlock.CodeFence, hazeState: HazeState?, source: MarkdownCodeSource?) {
        MarkdownCodeBlockElement(block, hazeState, source)
    }

    @Composable
    override fun Image(source: String, hazeState: HazeState?) {
        var preview by remember(source) { mutableStateOf(false) }
        MarkdownImageBlock(source, hazeState = hazeState, onClick = { preview = true })
        if (preview) ImagePreviewDialog(source, onDismiss = { preview = false })
    }
}

private object ChatInteraction : ContentInteraction {
    @Composable
    override fun expansion(defaultOpen: Boolean): MutableState<Boolean> {
        val ordinal = LocalReadOrdinal.current
        val initial = ordinal?.let { restoredExpansion(it) } ?: defaultOpen
        val expanded = rememberSaveable { mutableStateOf(initial) }
        if (ordinal != null) rememberReadExpansion(ordinal, expanded.value)
        return expanded
    }

    @Composable
    override fun onExpand(): () -> Unit {
        val anchor = LocalListAnchor.current
        return { anchor?.enterReading() }
    }

    @Composable
    override fun ReadingEntry() { ReadingOnEntry() }
}
