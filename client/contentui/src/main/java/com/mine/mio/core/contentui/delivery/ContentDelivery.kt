package com.mine.mio.core.contentui.delivery

import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import com.mine.mio.core.model.MonotonicTextStamps
import kotlin.math.ceil

const val LiveTextCatchUpMs = 100L
// 后端流已闭合时的排空（Drain）追赶时长：顺滑加速落地最后几行/表格，杜绝 1 帧砸出或拖尾过慢。
const val DrainTextCatchUpMs = 70L
const val MaxLiveTextCharsPerFrame = 160
// 大文本保护阈值：超过此长度禁止在主线程每 VSYNC 帧做全串 text.substring(0, count) 拷贝，
// 由上游增量中转站 AdaptiveDeltaDepot 负责平滑发货（≤16KB 仍走本地平滑揭示，兼容短/中段突发与回屏追赶）。
private const val MaxTypewriterFullCopyChars = 16_384

// 当前正文是否仍在本地打字机排空中（shown.length < text.length）：
// 供下游 Markdown 编译（保持 sourceFinished=false 防 epoch 颠簸）与气泡级 Drain 追踪共用。
val LocalTextDelivering = compositionLocalOf { false }

/** The displayed baseline survives a source handoff without replaying already visible text. */
class LiveTextBaseline {
    var source: String? = null
    var presented: Int = 0
}

private class LiveTextWriter(start: Int, val recovery: Boolean, draining: Boolean = false) {
    var count by mutableIntStateOf(start)
    var done by mutableStateOf(false)
    var draining by mutableStateOf(draining)
    var placed = false
}

private class TextSourceObservation(val baseline: LiveTextBaseline, foreground: Any?) {
    var source: String? = baseline.source
    var epoch: Any? = if (source == null) null else foreground
    var writer: LiveTextWriter? = null
    var motion = false
    // 只要本正文块在当前前台世代内处于过活跃流式态（allowNew=true），
    // 即便此前尚未触发过二次追加，后端结束符同帧带入的新尾字仍须走 Drain 平滑排空。
    var liveForeground = false
}

/** One adaptive source delivery path. An initial snapshot stays complete; a new source
 * starts at a Unicode boundary, then grows by natural lines/rows and elapsed-time demand. */
@Composable
fun ContentDelivery(
    text: String,
    ownerKey: Any?,
    foreground: Any?,
    entryKey: Any?,
    allowNew: Boolean,
    baseline: LiveTextBaseline? = null,
    paceRecovery: Boolean = false,
    recoveryHasSpace: () -> Boolean = { true },
    render: @Composable (String, Modifier) -> Unit,
) {
    val observation = remember(ownerKey) { TextSourceObservation(baseline ?: LiveTextBaseline(), foreground) }
    val state = observation.baseline
    if (text.length > MaxTypewriterFullCopyChars) {
        SideEffect {
            observation.source = text
            observation.epoch = foreground
            observation.writer = null
            observation.motion = false
            observation.liveForeground = foreground != null && allowNew
            state.source = text
            state.presented = text.length
        }
        CompositionLocalProvider(LocalTextDelivering provides false) {
            render(text, Modifier)
        }
        return
    }
    val writer = remember(text, foreground, entryKey, paceRecovery, allowNew) {
        val before = observation.source
        val isPrefix = before == null || isMonotonicPrefix(before, text)
        val appended = before == null || (text.length > before.length && isPrefix)
        val continuous = before == null || observation.epoch === foreground
        val activeForeground = (observation.motion || observation.liveForeground) && observation.epoch === foreground
        when {
            foreground == null || !continuous -> null
            observation.writer?.done == false && isPrefix -> {
                observation.writer?.also { if (!allowNew && !paceRecovery) it.draining = true }
            }
            // 对已在前台活跃流式过的正文块，即便后端已发送结束符（allowNew=false），
            // 收到追加尾字仍继续由打字机顺滑排空（Drain），绝不判 null 1 帧硬砸。
            !paceRecovery && !allowNew && !activeForeground -> null
            appended && (allowNew || paceRecovery || (before != null && activeForeground)) -> {
                val start = if (before == null) firstTextPrefixEnd(text) else state.presented.coerceIn(0, text.length)
                LiveTextWriter(start, paceRecovery, draining = !allowNew && !paceRecovery).apply {
                    if (start >= text.length) done = true
                }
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
            val catchUpMs = if (writer.draining) DrainTextCatchUpMs else LiveTextCatchUpMs
            writer.count = if (writer.recovery && !hasSpace()) target.length else {
                val proposed = nextLiveTextCount(writer.count, target.length, deltaMs, catchUpMs = catchUpMs)
                naturalTextPrefixEnd(target, writer.count, proposed, deltaMs)
            }
        }
    }
    val shown = if (writer != null && writer.count < text.length) text.substring(0, writer.count) else text
    val delivering = shown.length < text.length
    val motion = writer != null || observation.motion && observation.epoch === foreground
    val liveForeground = foreground != null && (allowNew || observation.liveForeground && observation.epoch === foreground)
    SideEffect {
        observation.source = text
        observation.epoch = foreground
        observation.writer = writer
        observation.motion = motion
        observation.liveForeground = liveForeground
        state.source = text
        state.presented = shown.length
    }
    // A snapshot's parser can replace an older retained artifact after this composition.
    // Only active streaming / typewriter drain owns outer size motion; once settled, remove the
    // outer spring so async Markdown images animate cleanly inside their own rounded cards without
    // restarting or clipping the whole message column.
    val animateGrowth = motion && (delivering || allowNew)
    val modifier = if (animateGrowth) Modifier.animateContentSize() else Modifier
    CompositionLocalProvider(LocalTextDelivering provides delivering) {
        render(shown, if (writer == null) modifier else modifier.onGloballyPositioned { writer.placed = true })
    }
}

fun nextLiveTextCount(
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

private fun isMonotonicPrefix(before: String, text: String): Boolean {
    if (before === text) return true
    if (text.length < before.length) return false
    val prevStamp = MonotonicTextStamps.lookup(before)
    val nextStamp = MonotonicTextStamps.lookup(text)
    if (prevStamp != null && nextStamp != null && prevStamp.chainId == nextStamp.chainId) {
        return nextStamp.version >= prevStamp.version
    }
    return text.startsWith(before)
}

private fun firstTextPrefixEnd(text: String): Int = if (text.isEmpty()) 0 else Character.charCount(text.codePointAt(0))

/** Dense Markdown and TeX can encode many tall rows in very few characters. Keep those
 * source boundaries together and budget natural units, never measured pixels or clipping. */
fun naturalTextPrefixEnd(text: String, current: Int, proposed: Int, deltaMs: Long): Int {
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

fun safeTextPrefixEnd(text: String, limit: Int): Int {
    var end = limit.coerceIn(0, text.length)
    if (end in 1 until text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
    return end
}
