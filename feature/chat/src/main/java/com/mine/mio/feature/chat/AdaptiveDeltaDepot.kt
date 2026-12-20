package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.LivePartBuffer
import com.mine.mio.core.model.PartDelta
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.Job
import kotlin.math.ceil

internal const val STREAM_COALESCE_MS: Long = 16L
internal const val THINKING_STREAM_COALESCE_MS: Long = 50L

/**
 * Pure adaptive playout step calculator for the incremental "coal depot" ([AdaptiveDeltaDepot]).
 *
 * - Smoothly meters steady arrival at natural cadence without per-frame full-string slicing.
 * - Automatically accelerates proportionally when a burst arrives (e.g. 50–100 tokens after a
 *   network stutter), catching up smoothly within [targetTicks] without snapping or falling behind.
 */
internal fun computeAdaptivePlayoutStep(
    backlogChars: Int,
    emaCharsPerTick: Double,
    isThinking: Boolean,
    draining: Boolean,
): Int {
    if (backlogChars <= 0) return 0
    val targetTicks = when {
        draining -> 2
        isThinking -> 3
        else -> 4
    }
    val catchUp = ceil(backlogChars.toDouble() / targetTicks).toInt()
    val rateFloor = ceil(emaCharsPerTick).toInt()
    val minStep = if (isThinking) 24 else 12
    val baseCap = if (isThinking) 1_600 else 640
    val dynamicCap = maxOf(baseCap, backlogChars / 2)
    return maxOf(catchUp, rateFloor, minStep)
        .coerceAtMost(dynamicCap)
        .coerceAtMost(backlogChars)
}

/** Avoids splitting UTF-16 surrogate pairs and gently snaps to a nearby newline/whitespace boundary. */
internal fun alignPlayoutEnd(buf: CharSequence, start: Int, proposedEnd: Int): Int {
    val limit = buf.length
    var end = proposedEnd.coerceIn(start, limit)
    if (end >= limit) return limit
    val snapMax = (end + 6).coerceAtMost(limit)
    for (i in end until snapMax) {
        val c = buf[i]
        if (c == '\n' || c == ' ') {
            end = i + 1
            break
        }
    }
    if (end > start && end < limit && buf[end - 1].isHighSurrogate()) {
        end++
    }
    return end.coerceAtMost(limit)
}

/**
 * Incremental "Coal Depot" (Adaptive Delta Playout Buffer) for live streaming replies.
 *
 * Replaces per-token full-string copying and VSYNC full-string `substring(0, count)`:
 * - Producer ([submitPartDeltas]) appends ONLY incremental deltas into a tiny O(backlog) queue.
 * - Consumer ticks at 16ms (body text) / 50ms (active thinking), metering out adaptive slices
 *   into a StringBuilder-backed [LivePartBuffer] and emitting a snapshot ONCE per frame tick.
 * - Pauses UI delivery while [scrollPaused] is true (producer keeps buffering losslessly) and
 *   resumes immediately when scrolling stops; [flushNow] drains 100% instantaneously on terminal.
 */
internal class AdaptiveDeltaDepot(
    private val scheduleFlushDelayed: (delayMs: Long, block: () -> Unit) -> Job?,
    private val onFlush: (key: String, parts: List<ChatMessagePart>, usage: TokenUsage?, stats: GenerationStats?) -> Unit,
) {
    constructor(
        scheduleFlush: (block: () -> Unit) -> Unit,
        onFlush: (key: String, parts: List<ChatMessagePart>, usage: TokenUsage?, stats: GenerationStats?) -> Unit,
    ) : this(scheduleFlushDelayed = { _, block -> scheduleFlush(block); null }, onFlush = onFlush)

    private sealed interface QueuedOp {
        class Structural(val op: PartDelta) : QueuedOp
        class TextChunk(val index: Int, val buf: StringBuilder, var cursor: Int = 0) : QueuedOp {
            val remaining: Int get() = buf.length - cursor
        }
        class ThinkingChunk(
            val index: Int,
            val buf: StringBuilder,
            var cursor: Int = 0,
            var finishedAt: Long? = null,
        ) : QueuedOp {
            val remaining: Int get() = buf.length - cursor
        }
    }

    private class Entry {
        val delivered = LivePartBuffer()
        val backlog = ArrayDeque<QueuedOp>()
        var backlogChars: Int = 0
        var arrivalSinceLastTick: Int = 0
        var emaCharsPerTick: Double = 0.0
        var hasContent: Boolean = false
        var statsDirty: Boolean = false
        var draining: Boolean = false
        var usage: TokenUsage? = null
        var stats: GenerationStats? = null
        var lastTailThinking: Boolean = false
    }

    private val entries = HashMap<String, Entry>()
    private val scheduledTokens = HashMap<String, Long>()
    private val scheduledJobs = HashMap<String, Job>()
    private var nextScheduleToken: Long = 0L
    private val deferred = LinkedHashSet<String>()
    private var scrollPaused: Boolean = false

    fun submitPartDeltas(key: String, deltas: List<PartDelta>) {
        if (deltas.isEmpty()) return
        val entry = entries.getOrPut(key) { Entry() }
        entry.hasContent = true
        for (op in deltas) enqueueOp(entry, op)
        scheduleIfNeeded(key, entry)
    }

    fun submitParts(key: String, parts: List<ChatMessagePart>) {
        val entry = entries.getOrPut(key) { Entry() }
        entry.hasContent = true
        entry.backlog.clear()
        entry.backlogChars = 0
        entry.backlog.addLast(QueuedOp.Structural(PartDelta.Reset(parts)))
        val tail = parts.lastOrNull { it !is ChatMessagePart.NativeState }
        entry.lastTailThinking = tail is ChatMessagePart.Thinking && tail.finishedAt == null
        scheduleIfNeeded(key, entry)
    }

    fun submitStats(key: String, usage: TokenUsage, stats: GenerationStats) {
        val entry = entries.getOrPut(key) { Entry() }
        entry.usage = usage
        entry.stats = stats
        entry.statsDirty = true
        scheduleIfNeeded(key, entry)
    }

    fun setScrollPaused(paused: Boolean) {
        if (scrollPaused == paused) return
        scrollPaused = paused
        if (!paused && deferred.isNotEmpty()) {
            val keys = deferred.toList()
            deferred.clear()
            for (key in keys) {
                cancelScheduled(key)
                entries[key]?.let { tickEntry(key, it) }
            }
        }
    }

    fun snapshotParts(key: String): List<ChatMessagePart>? {
        val entry = entries[key]?.takeIf { it.hasContent } ?: return null
        if (entry.backlog.isEmpty()) return entry.delivered.snapshot()
        val preview = LivePartBuffer(entry.delivered.snapshot())
        for (item in entry.backlog) applyQueuedAll(preview, item)
        return preview.snapshot()
    }

    fun pendingBacklogChars(key: String): Int = entries[key]?.backlogChars ?: 0

    internal fun hasEntry(key: String): Boolean =
        key in entries || key in scheduledTokens || key in deferred

    fun flushNow(key: String) {
        val hadScheduled = cancelScheduled(key)
        val hadDeferred = deferred.remove(key)
        val entry = entries[key] ?: return
        val hadWork = entry.backlog.isNotEmpty() || entry.statsDirty
        if (hadScheduled || hadDeferred || hadWork) {
            while (entry.backlog.isNotEmpty()) {
                applyQueuedAll(entry.delivered, entry.backlog.removeFirst())
            }
            entry.backlogChars = 0
            entry.arrivalSinceLastTick = 0
            entry.statsDirty = false
            entry.draining = false
            onFlush(key, entry.delivered.snapshot(), entry.usage, entry.stats)
        }
    }

    fun clear(key: String) {
        entries.remove(key)
        cancelScheduled(key)
        deferred.remove(key)
    }

    fun clearAll() {
        entries.clear()
        cancelAllScheduled()
        deferred.clear()
    }

    private fun enqueueOp(entry: Entry, op: PartDelta) {
        when (op) {
            is PartDelta.Reset -> {
                entry.backlog.clear()
                entry.backlogChars = 0
                entry.backlog.addLast(QueuedOp.Structural(op))
                val tail = op.parts.lastOrNull { it !is ChatMessagePart.NativeState }
                entry.lastTailThinking = tail is ChatMessagePart.Thinking && tail.finishedAt == null
            }
            is PartDelta.AppendPart -> {
                entry.backlog.addLast(QueuedOp.Structural(op))
                val part = op.part
                if (part !is ChatMessagePart.NativeState) entry.lastTailThinking = part is ChatMessagePart.Thinking && part.finishedAt == null
            }
            is PartDelta.ReplacePart -> {
                entry.backlog.addLast(QueuedOp.Structural(op))
                val part = op.part
                if (part is ChatMessagePart.Thinking) {
                    entry.lastTailThinking = part.finishedAt == null
                }
            }
            is PartDelta.AppendText -> {
                entry.lastTailThinking = false
                if (op.delta.isEmpty()) return
                val tail = entry.backlog.lastOrNull()
                if (tail is QueuedOp.TextChunk && tail.index == op.index) {
                    tail.buf.append(op.delta)
                } else {
                    entry.backlog.addLast(QueuedOp.TextChunk(op.index, StringBuilder(op.delta)))
                }
                entry.backlogChars += op.delta.length
                entry.arrivalSinceLastTick += op.delta.length
            }
            is PartDelta.AppendThinking -> {
                entry.lastTailThinking = op.finishedAt == null
                val tail = entry.backlog.lastOrNull()
                if (tail is QueuedOp.ThinkingChunk && tail.index == op.index) {
                    if (op.delta.isNotEmpty()) tail.buf.append(op.delta)
                    if (op.finishedAt != null) tail.finishedAt = op.finishedAt
                } else {
                    entry.backlog.addLast(
                        QueuedOp.ThinkingChunk(op.index, StringBuilder(op.delta), finishedAt = op.finishedAt),
                    )
                }
                if (op.delta.isNotEmpty()) {
                    entry.backlogChars += op.delta.length
                    entry.arrivalSinceLastTick += op.delta.length
                }
            }
            is PartDelta.AppendToolArguments -> {
                entry.lastTailThinking = false
                if (op.delta.isEmpty()) return
                val tail = entry.backlog.lastOrNull()
                if (tail is QueuedOp.Structural &&
                    tail.op is PartDelta.AppendToolArguments &&
                    tail.op.index == op.index
                ) {
                    entry.backlog.removeLast()
                    entry.backlog.addLast(
                        QueuedOp.Structural(PartDelta.AppendToolArguments(op.index, tail.op.delta + op.delta)),
                    )
                } else {
                    entry.backlog.addLast(QueuedOp.Structural(op))
                }
            }
        }
    }

    private fun cancelScheduled(key: String): Boolean {
        val hadToken = scheduledTokens.remove(key) != null
        scheduledJobs.remove(key)?.cancel()
        return hadToken
    }

    private fun cancelAllScheduled() {
        scheduledTokens.clear()
        if (scheduledJobs.isNotEmpty()) {
            val jobs = scheduledJobs.values.toList()
            scheduledJobs.clear()
            jobs.forEach { it.cancel() }
        }
    }

    private fun scheduleIfNeeded(key: String, entry: Entry) {
        if (scrollPaused) {
            deferred.add(key)
            return
        }
        if (key in scheduledTokens) return
        val token = ++nextScheduleToken
        scheduledTokens[key] = token
        val job = scheduleFlushDelayed(delayFor(entry)) {
            if (scheduledTokens[key] != token) return@scheduleFlushDelayed
            scheduledTokens.remove(key)
            scheduledJobs.remove(key)
            if (scrollPaused) {
                if (key in entries) deferred.add(key)
                return@scheduleFlushDelayed
            }
            entries[key]?.let { tickEntry(key, it) }
        }
        if (job != null && scheduledTokens[key] == token) {
            scheduledJobs[key] = job
        }
    }

    private fun tickEntry(key: String, entry: Entry) {
        val arrived = entry.arrivalSinceLastTick
        entry.arrivalSinceLastTick = 0
        // Smooth EMA over ticks: dampen single-tick bursts so catchUp spreads a sudden 100-token
        // dump smoothly across targetTicks instead of dumping it all on tick #1.
        val clampedSample = arrived.coerceAtMost(96).toDouble()
        entry.emaCharsPerTick = if (entry.emaCharsPerTick <= 0.0) {
            (arrived / 4.0).coerceAtMost(64.0)
        } else {
            entry.emaCharsPerTick * 0.90 + clampedSample * 0.10
        }

        // 1. Drain any leading structural ops immediately (e.g., Reset / AppendPart / ReplacePart).
        while (entry.backlog.firstOrNull() is QueuedOp.Structural) {
            val item = entry.backlog.removeFirst() as QueuedOp.Structural
            entry.delivered.apply(listOf(item.op))
        }

        // 2. Meter one adaptive slice of incremental text/thinking from the front of the warehouse.
        when (val front = entry.backlog.firstOrNull()) {
            is QueuedOp.TextChunk -> {
                val rem = front.remaining
                if (rem <= 0) {
                    entry.backlog.removeFirst()
                } else {
                    val step = computeAdaptivePlayoutStep(
                        backlogChars = entry.backlogChars,
                        emaCharsPerTick = entry.emaCharsPerTick,
                        isThinking = false,
                        draining = entry.draining,
                    )
                    val end = alignPlayoutEnd(front.buf, front.cursor, front.cursor + step)
                    val chunk = front.buf.substring(front.cursor, end)
                    val taken = end - front.cursor
                    front.cursor = end
                    entry.backlogChars = (entry.backlogChars - taken).coerceAtLeast(0)
                    entry.delivered.apply(listOf(PartDelta.AppendText(front.index, chunk)))
                    if (front.remaining <= 0) entry.backlog.removeFirst()
                }
            }
            is QueuedOp.ThinkingChunk -> {
                val rem = front.remaining
                if (rem <= 0) {
                    front.finishedAt?.let { fin ->
                        entry.delivered.apply(listOf(PartDelta.AppendThinking(front.index, "", fin)))
                    }
                    entry.backlog.removeFirst()
                } else {
                    val step = computeAdaptivePlayoutStep(
                        backlogChars = entry.backlogChars,
                        emaCharsPerTick = entry.emaCharsPerTick,
                        isThinking = true,
                        draining = entry.draining,
                    )
                    val end = alignPlayoutEnd(front.buf, front.cursor, front.cursor + step)
                    val chunk = front.buf.substring(front.cursor, end)
                    val taken = end - front.cursor
                    front.cursor = end
                    entry.backlogChars = (entry.backlogChars - taken).coerceAtLeast(0)
                    val completedChunk = front.remaining <= 0
                    entry.delivered.apply(
                        listOf(
                            PartDelta.AppendThinking(
                                index = front.index,
                                delta = chunk,
                                finishedAt = if (completedChunk) front.finishedAt else null,
                            ),
                        ),
                    )
                    if (completedChunk) entry.backlog.removeFirst()
                }
            }
            else -> Unit
        }

        entry.statsDirty = false
        onFlush(key, entry.delivered.snapshot(), entry.usage, entry.stats)

        // 3. If more coal remains in the depot, keep smoothly dispensing on the next tick.
        if (entry.backlog.isNotEmpty()) {
            scheduleIfNeeded(key, entry)
        }
    }

    private fun applyQueuedAll(target: LivePartBuffer, item: QueuedOp) {
        when (item) {
            is QueuedOp.Structural -> target.apply(listOf(item.op))
            is QueuedOp.TextChunk -> {
                if (item.remaining > 0) {
                    val rest = item.buf.substring(item.cursor, item.buf.length)
                    target.apply(listOf(PartDelta.AppendText(item.index, rest)))
                }
            }
            is QueuedOp.ThinkingChunk -> {
                val rest = if (item.remaining > 0) item.buf.substring(item.cursor, item.buf.length) else ""
                if (rest.isNotEmpty() || item.finishedAt != null) {
                    target.apply(listOf(PartDelta.AppendThinking(item.index, rest, item.finishedAt)))
                }
            }
        }
    }

    private fun delayFor(entry: Entry): Long {
        val thinkingActive = entry.lastTailThinking || entry.delivered.isTailOpenThinking()
        return if (thinkingActive && entry.backlog.firstOrNull() !is QueuedOp.TextChunk) {
            THINKING_STREAM_COALESCE_MS
        } else {
            STREAM_COALESCE_MS
        }
    }
}
