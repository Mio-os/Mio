package com.mine.mio.core.server.api

import com.mine.mio.core.model.ChatMessagePart

// 流式分片差量编码、重建与背压合并纯函数（服务端与远端客户端共享单一真相，杜绝双份算法漂移）。
object PartPatchCodec {

    // 计算 prev → next 的最小补丁集；无变化返回空列表，结构缩小或大面积改写直接回退 Reset。
    fun compute(prev: List<ChatMessagePart>, next: List<ChatMessagePart>): List<PartPatch> {
        if (prev == next) return emptyList()
        if (prev.isEmpty() || next.size < prev.size) {
            return listOf(PartPatch.Reset(next))
        }
        val ops = ArrayList<PartPatch>(4)
        var changedExisting = 0
        for (i in prev.indices) {
            val oldPart = prev[i]
            val newPart = next[i]
            if (oldPart == newPart) continue
            if (++changedExisting > MAX_INPLACE_PATCHES) {
                return listOf(PartPatch.Reset(next))
            }
            ops += diffSinglePart(i, oldPart, newPart)
        }
        for (i in prev.size until next.size) {
            ops += PartPatch.AppendPart(next[i])
        }
        return ops
    }

    // 队列背压合并：将同一 (sessionId, replyId) 的相邻 DisplayPartsDelta 合并为单一连续补丁集，
    // 保证按 LivePartBuffer 顺序重放 merge(a, b) 与依次重放 a、b 完全等价且 baseRev -> rev 链零断号。
    fun merge(first: List<PartPatch>, second: List<PartPatch>): List<PartPatch> {
        if (first.isEmpty()) return second
        if (second.isEmpty()) return first
        val resetIdx = second.indexOfLast { it is PartPatch.Reset }
        if (resetIdx >= 0) {
            return compact(second.subList(resetIdx, second.size))
        }
        val combined = ArrayList<PartPatch>(first.size + second.size)
        combined.addAll(first)
        for (op in second) {
            appendMerged(combined, op)
        }
        return combined
    }

    private fun compact(ops: List<PartPatch>): List<PartPatch> {
        val out = ArrayList<PartPatch>(ops.size)
        for (op in ops) appendMerged(out, op)
        return out
    }

    private fun appendMerged(acc: MutableList<PartPatch>, incoming: PartPatch) {
        if (incoming is PartPatch.Reset) {
            acc.clear()
            acc.add(incoming)
            return
        }
        val last = acc.lastOrNull()
        when {
            last is PartPatch.AppendText && incoming is PartPatch.AppendText && last.index == incoming.index -> {
                acc[acc.lastIndex] = PartPatch.AppendText(last.index, last.delta + incoming.delta)
            }
            last is PartPatch.AppendThinking && incoming is PartPatch.AppendThinking && last.index == incoming.index -> {
                acc[acc.lastIndex] = PartPatch.AppendThinking(
                    index = last.index,
                    delta = last.delta + incoming.delta,
                    finishedAt = incoming.finishedAt ?: last.finishedAt,
                )
            }
            last is PartPatch.AppendToolArguments && incoming is PartPatch.AppendToolArguments && last.index == incoming.index -> {
                acc[acc.lastIndex] = PartPatch.AppendToolArguments(last.index, last.delta + incoming.delta)
            }
            last is PartPatch.ReplacePart && incoming is PartPatch.ReplacePart && last.index == incoming.index -> {
                acc[acc.lastIndex] = incoming
            }
            last is PartPatch.ReplacePart && incoming is PartPatch.AppendToolArguments &&
                last.index == incoming.index && last.part is ChatMessagePart.Tool -> {
                acc[acc.lastIndex] = PartPatch.ReplacePart(
                    last.index,
                    last.part.copy(arguments = last.part.arguments + incoming.delta),
                )
            }
            last is PartPatch.ReplacePart && incoming is PartPatch.AppendText &&
                last.index == incoming.index && last.part is ChatMessagePart.Text -> {
                acc[acc.lastIndex] = PartPatch.ReplacePart(
                    last.index,
                    last.part.copy(content = last.part.content + incoming.delta),
                )
            }
            last is PartPatch.ReplacePart && incoming is PartPatch.AppendThinking &&
                last.index == incoming.index && last.part is ChatMessagePart.Thinking -> {
                acc[acc.lastIndex] = PartPatch.ReplacePart(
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

    private fun diffSinglePart(index: Int, oldPart: ChatMessagePart, newPart: ChatMessagePart): PartPatch = when {
        oldPart is ChatMessagePart.Text && newPart is ChatMessagePart.Text &&
            newPart.content.startsWith(oldPart.content) && newPart.content.length > oldPart.content.length ->
            PartPatch.AppendText(index, newPart.content.substring(oldPart.content.length))
        oldPart is ChatMessagePart.Thinking && newPart is ChatMessagePart.Thinking &&
            oldPart.createdAt == newPart.createdAt && newPart.content.startsWith(oldPart.content) ->
            PartPatch.AppendThinking(
                index = index,
                delta = newPart.content.substring(oldPart.content.length),
                finishedAt = newPart.finishedAt.takeIf { it != oldPart.finishedAt },
            )
        oldPart is ChatMessagePart.Tool && newPart is ChatMessagePart.Tool &&
            oldPart.name == newPart.name &&
            oldPart.content == newPart.content &&
            oldPart.running == newPart.running &&
            oldPart.status == newPart.status &&
            oldPart.jobId == newPart.jobId &&
            oldPart.toolCallId == newPart.toolCallId &&
            oldPart.thoughtSignature == newPart.thoughtSignature &&
            newPart.arguments.startsWith(oldPart.arguments) &&
            newPart.arguments.length > oldPart.arguments.length ->
            PartPatch.AppendToolArguments(index, newPart.arguments.substring(oldPart.arguments.length))
        else -> PartPatch.ReplacePart(index, newPart)
    }

    private const val MAX_INPLACE_PATCHES = 3

    fun toPatches(deltas: List<com.mine.mio.core.model.PartDelta>): List<PartPatch> = deltas.map { op ->
        when (op) {
            is com.mine.mio.core.model.PartDelta.Reset -> PartPatch.Reset(op.parts)
            is com.mine.mio.core.model.PartDelta.AppendPart -> PartPatch.AppendPart(op.part)
            is com.mine.mio.core.model.PartDelta.ReplacePart -> PartPatch.ReplacePart(op.index, op.part)
            is com.mine.mio.core.model.PartDelta.AppendText -> PartPatch.AppendText(op.index, op.delta)
            is com.mine.mio.core.model.PartDelta.AppendThinking -> PartPatch.AppendThinking(op.index, op.delta, op.finishedAt)
            is com.mine.mio.core.model.PartDelta.AppendToolArguments -> PartPatch.AppendToolArguments(op.index, op.delta)
        }
    }

    fun toDeltas(ops: List<PartPatch>): List<com.mine.mio.core.model.PartDelta> = ops.map { op ->
        when (op) {
            is PartPatch.Reset -> com.mine.mio.core.model.PartDelta.Reset(op.parts)
            is PartPatch.AppendPart -> com.mine.mio.core.model.PartDelta.AppendPart(op.part)
            is PartPatch.ReplacePart -> com.mine.mio.core.model.PartDelta.ReplacePart(op.index, op.part)
            is PartPatch.AppendText -> com.mine.mio.core.model.PartDelta.AppendText(op.index, op.delta)
            is PartPatch.AppendThinking -> com.mine.mio.core.model.PartDelta.AppendThinking(op.index, op.delta, op.finishedAt)
            is PartPatch.AppendToolArguments -> com.mine.mio.core.model.PartDelta.AppendToolArguments(op.index, op.delta)
        }
    }
}
