package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.EndpointAffinity
import com.mine.mio.feature.chat.message.document.PiecewiseIntervalMap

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

        // 自适应预算：基础速率 + 随积压比例平滑加速，单帧硬帽防多屏倾倒。
        val baseBudget = ((dtMs * BASE_CHARS_PER_SEC) / 1000L).toInt().coerceAtLeast(MIN_STEP_CHARS)
        val catchUp = (backlog / BACKLOG_DRAIN_DIVISOR).coerceAtLeast(0)
        val charBudget = (baseBudget + catchUp).coerceAtMost(MAX_CHARS_PER_FRAME)
        val target = advanceWithinLineCap(source, revealedChars, charBudget, MAX_NEWLINES_PER_FRAME)
        revealedChars = PiecewiseIntervalMap.clampToCodePointBoundary(source, target, EndpointAffinity.TRAILING)

        val drained = revealedChars >= total
        return CursorStep(
            revealedLength = revealedChars,
            completionMode = if (networkTerminal && drained) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR,
            hasBacklog = !drained,
        )
    }

    private fun advanceWithinLineCap(source: String, start: Int, charBudget: Int, maxNewlines: Int): Int {
        val limit = (start + charBudget).coerceAtMost(source.length)
        var newlines = 0
        var i = start
        while (i < limit) {
            if (source[i] == '\n') {
                newlines++
                if (newlines >= maxNewlines) return i + 1
            }
            i++
        }
        return limit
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
        private const val BASE_CHARS_PER_SEC = 180L
        private const val MIN_STEP_CHARS = 4
        private const val BACKLOG_DRAIN_DIVISOR = 8
        private const val MAX_CHARS_PER_FRAME = 180
        private const val MAX_NEWLINES_PER_FRAME = 3
    }
}
