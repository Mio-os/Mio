package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.EndpointAffinity
import com.mine.mio.feature.chat.message.document.PiecewiseIntervalMap
import com.mine.mio.feature.chat.message.document.SourceStamp
import kotlin.math.ceil

// 消费者级显现游标（取代 LiveTextSource 后台独立定时器）：
// 按前景帧时间 Δt 与当前积压动态计算每拍推进预算（自然行 + 字符自适应），
// 既保证首字立即显现，又避免突发大包一帧倾倒多屏；网络终态到达时不强制瞬吐全文，继续平滑排空。
internal class PresentationCursor(
    val consumerKey: ConsumerKey,
    initialRevealed: Int = 0,
) {
    var revealedChars: Int = initialRevealed.coerceAtLeast(0)
        private set

    var lastFrameNanos: Long = 0L
        private set

    private var source: String? = null
    private var foreground: Any? = null
    private var terminal = false
    private var chainEpoch = 1L
    private var sourceRevision = 0L
    private var payloadRevision = 0L
    private var motion = false
    private var recovery = false
    private var presentation: TextPresentation? = null

    val hasPendingFrames: Boolean get() = foreground != null && presentation?.hasBacklog == true

    /** A captured Home prefix is applied only when this source owner is first attached. */
    fun attachSource(
        fullSource: String,
        networkTerminal: Boolean,
        foreground: Any?,
        liveAppend: Boolean,
        paceRecovery: Boolean = false,
        initialBaseline: String? = null,
    ): TextPresentation {
        if (source == null && initialBaseline != null) {
            if (!fullSource.startsWith(initialBaseline)) {
                return observeSource(fullSource, networkTerminal, foreground, liveAppend = false)
            }
            observeSource(initialBaseline, networkTerminal && initialBaseline == fullSource, foreground, liveAppend = false)
            return observeSource(fullSource, networkTerminal, foreground, liveAppend = true, paceRecovery)
        }
        return observeSource(fullSource, networkTerminal, foreground, liveAppend, paceRecovery)
    }

    /** A new foreground or replaced source establishes one complete baseline, never a replay. */
    fun observeSource(
        fullSource: String,
        networkTerminal: Boolean,
        foreground: Any?,
        liveAppend: Boolean,
        paceRecovery: Boolean = false,
    ): TextPresentation {
        val previous = source
        val changed = previous != fullSource
        val replaced = previous != null && !fullSource.startsWith(previous)
        val newForeground = previous != null && this.foreground !== foreground
        if (changed || terminal != networkTerminal || sourceRevision == 0L) sourceRevision++
        if (replaced) chainEpoch++
        when {
            previous == null -> {
                val fresh = foreground != null && liveAppend && fullSource.isNotEmpty()
                snapToBaseline(if (fresh) Character.charCount(fullSource.codePointAt(0)) else fullSource.length)
                motion = fresh
                recovery = fresh && paceRecovery
            }
            foreground == null || newForeground || replaced -> {
                snapToBaseline(fullSource.length)
                motion = false
                recovery = false
            }
            changed -> {
                if (revealedChars < previous.length || liveAppend || paceRecovery) {
                    if (previous.isEmpty() && revealedChars == 0 && fullSource.isNotEmpty()) {
                        snapToBaseline(Character.charCount(fullSource.codePointAt(0)))
                    }
                    motion = true
                    recovery = paceRecovery
                } else snapToBaseline(fullSource.length)
            }
        }
        source = fullSource
        this.foreground = foreground
        terminal = networkTerminal
        return publish()
    }

    fun advancePresentationFrame(frameNanos: Long, recoveryHasSpace: Boolean = true): TextPresentation {
        val currentSource = checkNotNull(source) { "observeSource must precede a frame" }
        if (recovery && !recoveryHasSpace) snapToBaseline(currentSource.length)
        else advanceFrame(currentSource, frameNanos, terminal)
        return publish()
    }

    private fun publish(): TextPresentation {
        val currentSource = checkNotNull(source)
        val shown = currentSource.take(revealedChars.coerceIn(0, currentSource.length))
        val pending = shown.length < currentSource.length
        val mode = if (terminal && !pending) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR
        val previous = presentation
        if (previous == null || previous.releasedText != shown || previous.payloadStamp.chainEpoch != chainEpoch ||
            previous.payloadStamp.completionMode != mode
        ) payloadRevision++
        return TextPresentation(currentSource, shown,
            SourceStamp(chainEpoch, sourceRevision, if (terminal) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR),
            SourceStamp(chainEpoch, payloadRevision, mode), pending, motion).also { presentation = it }
    }

    // 历史消息 / Home 返回固定基线直接对齐，绝不从零逐字重播。
    fun snapToBaseline(targetChars: Int) {
        revealedChars = targetChars.coerceAtLeast(0)
        lastFrameNanos = 0L
    }

    // 源缩短/替换/换链时立刻夹紧，不保留越界旧游标。
    fun clampTo(sourceLength: Int) {
        if (revealedChars > sourceLength) {
            revealedChars = sourceLength.coerceAtLeast(0)
        }
    }

    // 单帧推进：仅由前景帧回调驱动；返回本拍后的已放行前缀长度与对应修复模式。
    // 当 networkTerminal=true 且游标追平 source.length 时，升级为 CompletionMode.TERMINAL。
    fun advanceFrame(
        source: String,
        frameNanos: Long,
        networkTerminal: Boolean,
    ): CursorStep {
        val total = source.length
        if (revealedChars > total) revealedChars = total
        val backlog = total - revealedChars
        if (backlog <= 0) {
            lastFrameNanos = frameNanos
            return CursorStep(
                revealedLength = total,
                completionMode = if (networkTerminal) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR,
                hasBacklog = false,
            )
        }
        val dtMs = if (lastFrameNanos == 0L || frameNanos <= lastFrameNanos) {
            FRAME_NOMINAL_MS
        } else {
            ((frameNanos - lastFrameNanos) / 1_000_000L).coerceIn(MIN_DT_MS, MAX_DT_MS)
        }
        lastFrameNanos = frameNanos

        val proposed = nextCount(revealedChars, total, dtMs)
        val target = naturalPrefixEnd(source, revealedChars, proposed, dtMs)
        revealedChars = PiecewiseIntervalMap.clampToCodePointBoundary(source, target, EndpointAffinity.TRAILING)

        val drained = revealedChars >= total
        return CursorStep(
            revealedLength = revealedChars,
            completionMode = if (networkTerminal && drained) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR,
            hasBacklog = !drained,
        )
    }

    data class CursorStep(
        val revealedLength: Int,
        val completionMode: CompletionMode,
        val hasBacklog: Boolean,
    )

    companion object {
        private const val FRAME_NOMINAL_MS = 16L
        private const val MIN_DT_MS = 4L
        private const val MAX_DT_MS = 50L
        const val CATCH_UP_MS = 100L
        const val MAX_CHARS_PER_FRAME = 160

        fun nextCount(current: Int, target: Int, deltaMs: Long): Int {
            if (current >= target) return target
            val step = ceil((target - current) * deltaMs.coerceAtLeast(1L).toDouble() / CATCH_UP_MS)
                .toInt().coerceIn(1, MAX_CHARS_PER_FRAME)
            return (current + step).coerceAtMost(target)
        }

        fun naturalPrefixEnd(text: String, current: Int, proposed: Int, deltaMs: Long): Int {
            var units = ceil(deltaMs.coerceAtLeast(1) * 8.0 / CATCH_UP_MS).toInt().coerceIn(1, 8)
            var end = current
            val limit = safePrefixEnd(text, proposed)
            while (end < limit) {
                val rowBreak = text[end] == '\n' || text[end] == '\\' && end + 1 < text.length && text[end + 1] == '\\'
                end += if (text[end] == '\\' && rowBreak) 2 else Character.charCount(text.codePointAt(end))
                if (rowBreak && --units == 0) break
            }
            return end.coerceAtLeast(if (current < text.length) current + Character.charCount(text.codePointAt(current)) else current)
        }

        fun safePrefixEnd(text: String, limit: Int): Int {
            var end = limit.coerceIn(0, text.length)
            if (end in 1 until text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
            return end
        }
    }
}
