package com.mine.mio.feature.chat.message

import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import kotlin.math.ceil

internal const val LiveTextCatchUpMs = 100L
internal const val MaxLiveTextCharsPerFrame = 160

/** The displayed baseline survives a source handoff without replaying already visible text. */
internal class LiveTextBaseline {
    var source: String? = null
    var presented: Int = 0
}

private class LiveTextWriter(start: Int, val recovery: Boolean) {
    var count by mutableIntStateOf(start)
    var done by mutableStateOf(false)
    var placed = false
}

private class TextSourceObservation(val baseline: LiveTextBaseline, foreground: Any?) {
    var source: String? = baseline.source
    var epoch: Any? = if (source == null) null else foreground
    var writer: LiveTextWriter? = null
    var motion = false
}

/** One adaptive source delivery path. An initial snapshot stays complete; a new source
 * starts at a Unicode boundary, then grows by natural lines/rows and elapsed-time demand. */
@Composable
internal fun LiveTextSource(
    text: String,
    baseline: LiveTextBaseline? = null,
    paceRecovery: Boolean = false,
    recoveryHasSpace: () -> Boolean = { true },
    render: @Composable (String, Modifier) -> Unit,
) {
    val part = LocalReadPart.current
    val entry = LocalStreamBlockEntry.current
    val foreground = if (com.mine.mio.core.designsystem.component.LocalNavForeground.current) {
        LocalStreamForeground.current?.value
    } else null
    val observation = remember(part) { TextSourceObservation(baseline ?: LiveTextBaseline(), foreground) }
    val state = observation.baseline
    val writer = remember(text, foreground, entry, paceRecovery) {
        val before = observation.source
        val appended = before == null || (text.length > before.length && text.startsWith(before))
        val continuous = before == null || observation.epoch === foreground
        when {
            foreground == null || !continuous -> null
            observation.writer?.done == false && (before == null || text.startsWith(before)) -> observation.writer
            !paceRecovery && entry?.isCurrent != true -> null
            appended -> {
                val start = if (before == null) firstTextPrefixEnd(text) else state.presented.coerceIn(0, text.length)
                LiveTextWriter(start, paceRecovery).apply { if (start >= text.length) done = true }
            }
            else -> null
        }
    }
    val latest by rememberUpdatedState(text)
    val hasSpace by rememberUpdatedState(recoveryHasSpace)
    if (writer != null && !writer.done) LaunchedEffect(writer) {
        var lastFrameNs = 0L
        while (true) {
            val frameNs = withFrameNanos { it }
            if (!writer.placed) continue
            val target = latest
            if (writer.count >= target.length) { writer.done = true; break }
            val deltaMs = if (lastFrameNs == 0L) 16L else ((frameNs - lastFrameNs) / 1_000_000L).coerceAtLeast(1L)
            lastFrameNs = frameNs
            writer.count = if (writer.recovery && !hasSpace()) target.length else {
                val proposed = nextLiveTextCount(writer.count, target.length, deltaMs)
                naturalTextPrefixEnd(target, writer.count, proposed, deltaMs)
            }
        }
    }
    val shown = if (writer != null && writer.count < text.length) text.substring(0, writer.count) else text
    val motion = writer != null || observation.motion && observation.epoch === foreground
    SideEffect {
        observation.source = text
        observation.epoch = foreground
        observation.writer = writer
        observation.motion = motion
        state.source = text
        state.presented = shown.length
    }
    // A snapshot's parser can replace an older retained artifact after this composition.
    // Only the verified writer owns size motion; restored parse delivery stays natural.
    val modifier = if (motion) Modifier.animateContentSize() else Modifier
    render(shown, if (writer == null) modifier else modifier.onGloballyPositioned { writer.placed = true })
}

internal fun nextLiveTextCount(
    current: Int,
    target: Int,
    deltaMs: Long,
    catchUpMs: Long = LiveTextCatchUpMs,
    maxCharsPerFrame: Int = MaxLiveTextCharsPerFrame,
): Int {
    if (current >= target) return target
    val pending = target - current
    val step = ceil(pending * (deltaMs.coerceAtLeast(1L).toDouble() / catchUpMs.coerceAtLeast(1L)))
        .toInt().coerceIn(1, maxCharsPerFrame)
    return (current + step).coerceAtMost(target)
}

private fun firstTextPrefixEnd(text: String): Int = if (text.isEmpty()) 0 else Character.charCount(text.codePointAt(0))

/** Dense Markdown and TeX can encode many tall rows in very few characters. Keep those
 * source boundaries together and budget natural units, never measured pixels or clipping. */
internal fun naturalTextPrefixEnd(text: String, current: Int, proposed: Int, deltaMs: Long): Int {
    val units = ceil(deltaMs.coerceAtLeast(1) * 8.0 / LiveTextCatchUpMs).toInt().coerceIn(1, 8)
    var remaining = units
    var end = current
    val limit = safeTextPrefixEnd(text, proposed)
    while (end < limit) {
        val rowBreak = text[end] == '\n' || text[end] == '\\' && end + 1 < text.length && text[end + 1] == '\\'
        end += if (text[end] == '\\' && rowBreak) 2 else Character.charCount(text.codePointAt(end))
        if (rowBreak && --remaining == 0) break
    }
    return end.coerceAtLeast(if (current < text.length) current + Character.charCount(text.codePointAt(current)) else current)
}

internal fun safeTextPrefixEnd(text: String, limit: Int): Int {
    var end = limit.coerceIn(0, text.length)
    if (end in 1 until text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
    return end
}
