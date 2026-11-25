package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import kotlin.math.ceil

// 自适应字流追赶参数：小包在 ~100ms 窗口内顺滑贴合模型吐字节奏，超大单包按软上限分多帧快速冲出，
// 既杜绝一帧砸出整屏，也不用固定 px/帧硬裁剪卷帘门拖慢手感。
internal const val LiveTextCatchUpMs = 100L
internal const val InitialLiveTextChars = 160
internal const val MaxLiveTextCharsPerFrame = 160

/** 记录最近已呈现的源文本与长度，供 Home 恢复接棒实时续写时保持连续基线、不重播已显示正文。 */
internal class LiveTextBaseline {
    var source: String? = null
    var presented: Int = 0
}

private class LiveTextWriter(start: Int, val placement: StreamTailPlacement) {
    var count by mutableIntStateOf(start)
    var done by mutableStateOf(false)
}

private class TextSourceObservation(val baseline: LiveTextBaseline, foreground: Any?) {
    var source: String? = baseline.source
    var epoch: Any? = if (source == null) null else foreground
    var writer: LiveTextWriter? = null
}

/** 仅对确认属于当前前台观察期的实时追加做自适应字流追赶；历史/恢复快照保持自然整段直出。 */
@Composable
internal fun LiveTextSource(
    text: String,
    baseline: LiveTextBaseline? = null,
    render: @Composable (String, Modifier) -> Unit,
) {
    val part = LocalReadPart.current
    val entry = LocalStreamBlockEntry.current
    val foreground = if (com.mine.mio.core.designsystem.component.LocalNavForeground.current) {
        LocalStreamForeground.current?.value
    } else null
    val observation = remember(part) { TextSourceObservation(baseline ?: LiveTextBaseline(), foreground) }
    val state = observation.baseline
    val writer = remember(text, foreground, entry) {
        val before = observation.source
        val appended = before == null || (text.length > before.length && text.startsWith(before))
        val continuous = before == null || observation.epoch === foreground
        when {
            foreground == null || !continuous -> null
            observation.writer?.done == false && (before == null || text.startsWith(before)) -> observation.writer
            entry?.isCurrent != true -> null
            appended -> {
                val start = if (before == null) {
                    safeTextPrefixEnd(text, minOf(text.length, InitialLiveTextChars))
                } else {
                    state.presented.coerceIn(0, text.length)
                }
                LiveTextWriter(start, entry.placement).apply {
                    if (start >= text.length) done = true
                }
            }
            else -> null
        }
    }
    val latest by rememberUpdatedState(text)
    if (writer != null && !writer.done) {
        DisposableEffect(writer) {
            writer.placement.writing(true)
            onDispose { writer.placement.writing(false) }
        }
        LaunchedEffect(writer) {
            var lastFrameNs = 0L
            while (true) {
                val frameNs = withFrameNanos { it }
                val target = latest
                if (writer.count >= target.length) {
                    writer.done = true
                    break
                }
                val deltaMs = if (lastFrameNs == 0L) 16L else ((frameNs - lastFrameNs) / 1_000_000L).coerceAtLeast(1L)
                lastFrameNs = frameNs
                val next = nextLiveTextCount(writer.count, target.length, deltaMs)
                writer.count = safeTextPrefixEnd(target, next).coerceAtLeast(
                    (writer.count + 1).coerceAtMost(target.length),
                )
            }
        }
    }
    val shown = if (writer != null && writer.count < text.length) {
        text.substring(0, safeTextPrefixEnd(text, writer.count))
    } else {
        text
    }
    SideEffect {
        observation.source = text
        observation.epoch = foreground
        observation.writer = writer
        state.source = text
        state.presented = shown.length
    }
    render(shown, Modifier.streamContentSize(shown))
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
        .toInt()
        .coerceIn(1, maxCharsPerFrame)
    return (current + step).coerceAtMost(target)
}

internal fun safeTextPrefixEnd(text: String, limit: Int): Int {
    var end = limit.coerceIn(0, text.length)
    if (end in 1 until text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) {
        end--
    }
    return end
}
