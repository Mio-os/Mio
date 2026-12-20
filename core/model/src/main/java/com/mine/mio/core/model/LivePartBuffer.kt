package com.mine.mio.core.model

import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * Monotonic append identity stamp attached by [LivePartBuffer] to materialized live strings.
 * Allows downstream compilers ([ContentSession] / [ChatDocumentCompiler]) to prove pure-append
 * continuation in O(1) via object identity without rescanning 500k+ chars with `startsWith()`.
 */
data class MonotonicTextStamp(val chainId: Long, val version: Long)

object MonotonicTextStamps {
    private const val RING_SIZE = 32
    private class Entry(val ref: WeakReference<String>, val stamp: MonotonicTextStamp)

    private val nextChain = AtomicLong(1L)
    private val cursor = AtomicInteger(0)
    private val entries = AtomicReferenceArray<Entry?>(RING_SIZE)

    fun nextChainId(): Long = nextChain.getAndIncrement()

    fun record(text: String, chainId: Long, version: Long) {
        if (text.isEmpty()) return
        val idx = cursor.getAndIncrement() and (RING_SIZE - 1)
        entries.set(idx, Entry(WeakReference(text), MonotonicTextStamp(chainId, version)))
    }

    fun lookup(text: String): MonotonicTextStamp? {
        if (text.isEmpty()) return null
        for (i in 0 until RING_SIZE) {
            val e = entries.get(i) ?: continue
            if (e.ref.get() === text) return e.stamp
        }
        return null
    }
}

/**
 * Native incremental delta operations on a live assistant message's parts list.
 * Flows end-to-end across core:agent -> core:kernel -> core:server -> core:remote -> feature:chat
 * so streaming hot paths operate in O(delta) with zero full-string copying or reverse-diffing.
 */
sealed interface PartDelta {
    data class Reset(val parts: List<ChatMessagePart>) : PartDelta
    data class AppendPart(val part: ChatMessagePart) : PartDelta
    data class ReplacePart(val index: Int, val part: ChatMessagePart) : PartDelta
    data class AppendText(val index: Int, val delta: String) : PartDelta
    data class AppendThinking(
        val index: Int,
        val delta: String,
        val finishedAt: Long? = null,
    ) : PartDelta
    data class AppendToolArguments(val index: Int, val delta: String) : PartDelta
}

/**
 * O(delta) queue-coalescing helper for adjacent [PartDelta] batches.
 */
object PartDeltaMerge {
    fun merge(first: List<PartDelta>, second: List<PartDelta>): List<PartDelta> {
        if (first.isEmpty()) return second
        if (second.isEmpty()) return first
        val resetIdx = second.indexOfLast { it is PartDelta.Reset }
        if (resetIdx >= 0) {
            return compact(second.subList(resetIdx, second.size))
        }
        val combined = ArrayList<PartDelta>(first.size + second.size)
        for (op in first) appendMerged(combined, op)
        for (op in second) appendMerged(combined, op)
        return combined
    }

    private fun compact(ops: List<PartDelta>): List<PartDelta> {
        val out = ArrayList<PartDelta>(ops.size)
        for (op in ops) appendMerged(out, op)
        return out
    }

    private fun appendMerged(acc: MutableList<PartDelta>, incoming: PartDelta) {
        if (incoming is PartDelta.Reset) {
            acc.clear()
            acc.add(incoming)
            return
        }
        val last = acc.lastOrNull()
        when {
            last is PartDelta.AppendText && incoming is PartDelta.AppendText && last.index == incoming.index -> {
                acc[acc.lastIndex] = PartDelta.AppendText(last.index, last.delta + incoming.delta)
            }
            last is PartDelta.AppendThinking && incoming is PartDelta.AppendThinking && last.index == incoming.index -> {
                acc[acc.lastIndex] = PartDelta.AppendThinking(
                    index = last.index,
                    delta = last.delta + incoming.delta,
                    finishedAt = incoming.finishedAt ?: last.finishedAt,
                )
            }
            last is PartDelta.AppendToolArguments && incoming is PartDelta.AppendToolArguments && last.index == incoming.index -> {
                acc[acc.lastIndex] = PartDelta.AppendToolArguments(last.index, last.delta + incoming.delta)
            }
            last is PartDelta.ReplacePart && incoming is PartDelta.ReplacePart && last.index == incoming.index -> {
                acc[acc.lastIndex] = incoming
            }
            last is PartDelta.ReplacePart && incoming is PartDelta.AppendToolArguments &&
                last.index == incoming.index && last.part is ChatMessagePart.Tool -> {
                acc[acc.lastIndex] = PartDelta.ReplacePart(
                    last.index,
                    last.part.copy(arguments = last.part.arguments + incoming.delta),
                )
            }
            last is PartDelta.ReplacePart && incoming is PartDelta.AppendText &&
                last.index == incoming.index && last.part is ChatMessagePart.Text -> {
                acc[acc.lastIndex] = PartDelta.ReplacePart(
                    last.index,
                    last.part.copy(content = last.part.content + incoming.delta),
                )
            }
            last is PartDelta.ReplacePart && incoming is PartDelta.AppendThinking &&
                last.index == incoming.index && last.part is ChatMessagePart.Thinking -> {
                acc[acc.lastIndex] = PartDelta.ReplacePart(
                    last.index,
                    last.part.copy(
                        content = last.part.content + incoming.delta,
                        finishedAt = incoming.finishedAt ?: last.part.finishedAt,
                    ),
                )
            }
            else -> acc.add(incoming)
        }
    }
}

/**
 * Append-only StringBuilder-backed mutable buffer for live streaming assistant parts.
 *
 * - Every incoming text/thinking chunk appends directly into a slot's [StringBuilder] in O(delta).
 * - Unchanged slots cache their immutable [ChatMessagePart] instance so [snapshot] only allocates
 *   a [String] for the single dirty active slot, and ONLY when explicitly materialized at frame
 *   boundaries, tool checkpoints, or `/watch` snapshot hydration.
 */
class LivePartBuffer(initial: List<ChatMessagePart> = emptyList()) {
    private sealed interface Slot {
        fun materialize(): ChatMessagePart
    }

    private class TextSlot(
        val buf: StringBuilder,
        var cached: ChatMessagePart.Text? = null,
        val chainId: Long = MonotonicTextStamps.nextChainId(),
        var appendVersion: Long = 1L,
    ) : Slot {
        init {
            cached?.let { MonotonicTextStamps.record(it.content, chainId, appendVersion) }
        }

        override fun materialize(): ChatMessagePart.Text =
            cached ?: ChatMessagePart.Text(buf.toString()).also {
                MonotonicTextStamps.record(it.content, chainId, appendVersion)
                cached = it
            }
    }

    private class ThinkingSlot(
        val buf: StringBuilder,
        val createdAt: Long,
        var finishedAt: Long?,
        var signature: String?,
        var cached: ChatMessagePart.Thinking? = null,
        val chainId: Long = MonotonicTextStamps.nextChainId(),
        var appendVersion: Long = 1L,
    ) : Slot {
        init {
            cached?.let { MonotonicTextStamps.record(it.content, chainId, appendVersion) }
        }

        override fun materialize(): ChatMessagePart.Thinking =
            cached ?: ChatMessagePart.Thinking(
                content = buf.toString(),
                createdAt = createdAt,
                finishedAt = finishedAt,
                signature = signature,
            ).also {
                MonotonicTextStamps.record(it.content, chainId, appendVersion)
                cached = it
            }
    }

    private class ToolSlot(
        var base: ChatMessagePart.Tool,
        val argsBuf: StringBuilder,
        var cached: ChatMessagePart.Tool? = null,
    ) : Slot {
        override fun materialize(): ChatMessagePart.Tool =
            cached ?: base.copy(arguments = argsBuf.toString()).also {
                base = it
                cached = it
            }
    }

    private class StaticSlot(var part: ChatMessagePart) : Slot {
        override fun materialize(): ChatMessagePart = part
    }

    private val slots = ArrayList<Slot>(initial.size.coerceAtLeast(4))
    private var cachedSnapshot: List<ChatMessagePart>? = null

    init {
        if (initial.isNotEmpty()) reset(initial)
    }

    val size: Int get() = slots.size
    fun isEmpty(): Boolean = slots.isEmpty()

    fun isTailOpenThinking(): Boolean {
        val last = slots.lastOrNull() as? ThinkingSlot ?: return false
        return last.finishedAt == null
    }

    fun reset(parts: List<ChatMessagePart>) {
        slots.clear()
        for (part in parts) slots.add(wrapSlot(part))
        cachedSnapshot = if (parts.isEmpty()) emptyList() else parts.toList()
    }

    fun clear() {
        slots.clear()
        cachedSnapshot = emptyList()
    }

    fun appendThinking(delta: String, nowMs: Long): PartDelta {
        cachedSnapshot = null
        val last = slots.lastOrNull() as? ThinkingSlot
        if (last != null) {
            last.buf.append(delta)
            last.appendVersion++
            last.cached = null
            return PartDelta.AppendThinking(slots.lastIndex, delta)
        }
        val part = ChatMessagePart.Thinking(delta, createdAt = nowMs)
        slots.add(ThinkingSlot(StringBuilder(delta), createdAt = nowMs, finishedAt = null, signature = null, cached = part))
        return PartDelta.AppendPart(part)
    }

    fun appendText(delta: String, nowMs: Long): List<PartDelta> {
        cachedSnapshot = null
        val ops = ArrayList<PartDelta>(2)
        val last = slots.lastOrNull()
        when (last) {
            is ThinkingSlot -> {
                if (last.finishedAt == null) {
                    last.finishedAt = nowMs
                    last.cached = null
                    ops.add(PartDelta.AppendThinking(slots.lastIndex, "", finishedAt = nowMs))
                }
                val part = ChatMessagePart.Text(delta)
                slots.add(TextSlot(StringBuilder(delta), cached = part))
                ops.add(PartDelta.AppendPart(part))
            }
            is TextSlot -> {
                last.buf.append(delta)
                last.appendVersion++
                last.cached = null
                ops.add(PartDelta.AppendText(slots.lastIndex, delta))
            }
            else -> {
                val part = ChatMessagePart.Text(delta)
                slots.add(TextSlot(StringBuilder(delta), cached = part))
                ops.add(PartDelta.AppendPart(part))
            }
        }
        return ops
    }

    fun closeOpenThinking(nowMs: Long): PartDelta? {
        val last = slots.lastOrNull() as? ThinkingSlot ?: return null
        if (last.finishedAt != null) return null
        cachedSnapshot = null
        last.finishedAt = nowMs
        last.cached = null
        return PartDelta.AppendThinking(slots.lastIndex, "", finishedAt = nowMs)
    }

    fun appendPart(part: ChatMessagePart): PartDelta {
        cachedSnapshot = null
        slots.add(wrapSlot(part))
        return PartDelta.AppendPart(part)
    }

    fun replacePart(index: Int, part: ChatMessagePart): PartDelta? {
        if (index !in slots.indices) return null
        cachedSnapshot = null
        slots[index] = wrapSlot(part)
        return PartDelta.ReplacePart(index, part)
    }

    fun apply(deltas: List<PartDelta>): Boolean {
        if (deltas.isEmpty()) return true
        cachedSnapshot = null
        for (op in deltas) {
            when (op) {
                is PartDelta.Reset -> {
                    slots.clear()
                    for (part in op.parts) slots.add(wrapSlot(part))
                }
                is PartDelta.AppendPart -> slots.add(wrapSlot(op.part))
                is PartDelta.ReplacePart -> {
                    if (op.index !in slots.indices) return false
                    slots[op.index] = wrapSlot(op.part)
                }
                is PartDelta.AppendText -> {
                    val slot = slots.getOrNull(op.index) as? TextSlot ?: return false
                    if (op.delta.isNotEmpty()) {
                        slot.buf.append(op.delta)
                        slot.appendVersion++
                        slot.cached = null
                    }
                }
                is PartDelta.AppendThinking -> {
                    val slot = slots.getOrNull(op.index) as? ThinkingSlot ?: return false
                    if (op.delta.isNotEmpty()) {
                        slot.buf.append(op.delta)
                        slot.appendVersion++
                        slot.cached = null
                    }
                    if (op.finishedAt != null && slot.finishedAt != op.finishedAt) {
                        slot.finishedAt = op.finishedAt
                        slot.cached = null
                    }
                }
                is PartDelta.AppendToolArguments -> {
                    val slot = slots.getOrNull(op.index) as? ToolSlot ?: return false
                    if (op.delta.isNotEmpty()) {
                        slot.argsBuf.append(op.delta)
                        slot.cached = null
                    }
                }
            }
        }
        return true
    }

    fun snapshot(): List<ChatMessagePart> {
        cachedSnapshot?.let { return it }
        if (slots.isEmpty()) return emptyList<ChatMessagePart>().also { cachedSnapshot = it }
        val out = ArrayList<ChatMessagePart>(slots.size)
        for (slot in slots) out.add(slot.materialize())
        cachedSnapshot = out
        return out
    }

    fun syncTo(target: MutableList<ChatMessagePart>) {
        target.clear()
        if (slots.isEmpty()) return
        for (slot in slots) target.add(slot.materialize())
    }

    private fun wrapSlot(part: ChatMessagePart): Slot = when (part) {
        is ChatMessagePart.Text -> TextSlot(StringBuilder(part.content), cached = part)
        is ChatMessagePart.Thinking -> ThinkingSlot(
            buf = StringBuilder(part.content),
            createdAt = part.createdAt,
            finishedAt = part.finishedAt,
            signature = part.signature,
            cached = part,
        )
        is ChatMessagePart.Tool -> ToolSlot(
            base = part,
            argsBuf = StringBuilder(part.arguments),
            cached = part,
        )
        else -> StaticSlot(part)
    }
}
