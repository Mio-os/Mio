package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.parts.richtext.LocalChatProjector
import java.util.concurrent.atomic.AtomicLong

/** Source completion and visible completion are distinct; only payloadStamp controls parsing. */
internal data class TextPresentation(
    val fullSource: String,
    val releasedText: String,
    val sourceStamp: SourceStamp,
    val payloadStamp: SourceStamp,
    val hasBacklog: Boolean,
    val animating: Boolean,
)

internal val LocalPresentationConsumer = compositionLocalOf<ConsumerKey?> { null }
internal val LocalPresentationSourceKey = compositionLocalOf<Any?> { null }
internal val LocalTextPresentation = compositionLocalOf<TextPresentation?> { null }
private val ConsumerSequence = AtomicLong()

internal class TextPresentationState internal constructor(
    private val cursor: PresentationCursor,
    initial: TextPresentation,
) {
    var current by mutableStateOf(initial)
        private set
    private var placed = false

    fun markPlaced() { placed = true }

    internal fun observe(source: String, terminal: Boolean, foreground: Any?, live: Boolean, recovery: Boolean) {
        val next = cursor.observeSource(source, terminal, foreground, live, recovery)
        if (current.payloadStamp.chainEpoch != next.payloadStamp.chainEpoch) placed = false
        current = next
    }

    internal fun frame(nanos: Long, hasSpace: Boolean) {
        if (placed) current = cursor.advancePresentationFrame(nanos, hasSpace)
    }

    internal val pending: Boolean get() = cursor.hasPendingFrames
}

/** One foreground frame loop per source; consumers share immutable artifacts, never reveal cursors. */
@Composable
internal fun rememberTextPresentation(
    fullSource: String,
    networkTerminal: Boolean,
    sourceKey: Any,
    foreground: Any?,
    liveAppend: Boolean,
    paceRecovery: Boolean = false,
    recoveryHasSpace: () -> Boolean = { true },
    initialBaseline: String? = null,
    consumerKey: ConsumerKey? = null,
): TextPresentationState {
    val projector = LocalChatProjector.current
    val privateConsumer = remember { ConsumerKey("text:${ConsumerSequence.incrementAndGet()}", 0L) }
    val consumer = consumerKey ?: LocalPresentationConsumer.current ?: privateConsumer
    val state = remember(projector, consumer, sourceKey) {
        val cursor = projector.cursorFor(consumer, sourceKey = sourceKey)
        TextPresentationState(cursor, cursor.attachSource(fullSource, networkTerminal, foreground, liveAppend, paceRecovery, initialBaseline))
    }
    remember(state, fullSource, networkTerminal, foreground, liveAppend, paceRecovery) {
        state.observe(fullSource, networkTerminal, foreground, liveAppend, paceRecovery)
    }
    val hasSpace by rememberUpdatedState(recoveryHasSpace)
    if (foreground != null && state.current.hasBacklog) LaunchedEffect(state, foreground) {
        while (state.pending) {
            val nanos = withFrameNanos { it }
            state.frame(nanos, hasSpace())
        }
    }
    DisposableEffect(projector, consumer, sourceKey) {
        onDispose {
            projector.releaseCursor(consumer, sourceKey)
            if (consumer == privateConsumer) projector.releaseConsumer(consumer)
        }
    }
    return state
}
