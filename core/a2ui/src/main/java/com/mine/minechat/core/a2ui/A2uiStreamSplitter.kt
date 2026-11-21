package com.mine.minechat.core.a2ui

import com.mine.minechat.core.model.A2uiProtocol.CLOSE_TAG
import com.mine.minechat.core.model.A2uiProtocol.OPEN_TAG

// A2UI 流分裂器：把模型文本流（逐 chunk 喂入）切成「块外正文」与「A2UI 块生命周期」两类事实。
// 移植自官方 TS Agent SDK 的流式语义（blocks.js），按 MineChat 形态裁剪：
// - 哨兵标签可跨 chunk 劈半——「可能是标签前缀」的尾巴扣住不放行，下个 chunk 续扫；
// - 块外正文原样透传（Prose），紧邻标签的 markdown 代码栅栏剥掉（模型爱把块包进 ```json）；
// - 块内全文累计进 raw（含标签本身——BlockClosed 前最后一次 BlockAppended 即闭标签）。
// 状态机只有 outside/inside 两态，无嵌套（协议不嵌套块）。

/** 分裂事件：按到达序消费，Prose 与块事件交错即原始输出顺序 */
sealed interface A2uiSplitEvent {
    /** 块外正文（已剥紧邻栅栏） */
    data class Prose(val text: String) : A2uiSplitEvent

    /** 块开：消费方应落 A2ui part，raw 以开标签起步 */
    data object BlockOpened : A2uiSplitEvent

    /** 块内追加（含闭标签——BlockClosed 紧随其后的最后一次追加） */
    data class BlockAppended(val text: String) : A2uiSplitEvent

    /** 块闭：raw 已完整（含闭标签），closed 由消费方从 raw 尾推导 */
    data object BlockClosed : A2uiSplitEvent
}

class A2uiStreamSplitter {

    private val pending = StringBuilder()
    private var inside = false
    // 块闭后紧邻的 ``` 收尾栅栏吞掉（开侧栅栏在 Prose 尾剥；两侧对称）
    private var fenceSkip = false

    /** 喂入一个流式 chunk，返回本 chunk 激起的全部事件（可能为空——尾巴扣住不放行时） */
    fun feed(chunk: String): List<A2uiSplitEvent> {
        pending.append(chunk)
        val events = mutableListOf<A2uiSplitEvent>()
        while (true) {
            val tag = if (inside) CLOSE_TAG else OPEN_TAG
            val idx = pending.indexOf(tag)
            if (idx < 0) break
            if (!inside) {
                emitProseBefore(events, idx)
                events += A2uiSplitEvent.BlockOpened
                inside = true
            } else {
                if (idx > 0) events += A2uiSplitEvent.BlockAppended(pending.substring(0, idx))
                events += A2uiSplitEvent.BlockAppended(CLOSE_TAG)
                events += A2uiSplitEvent.BlockClosed
                inside = false
                fenceSkip = true
            }
            pending.delete(0, idx + tag.length)
        }
        // 收尾栅栏定界（块闭后）：全空白/栅栏没到齐先扣住，栅栏齐了吞掉，不是栅栏放行
        if (fenceSkip && !inside && !consumeClosingFence()) return events
        // 没有完整标签：放行到「可能是标签前缀」的尾巴为止
        val tag = if (inside) CLOSE_TAG else OPEN_TAG
        val release = pending.length - tagPrefixHold(pending, tag)
        if (release > 0) {
            val text = pending.substring(0, release)
            pending.delete(0, release)
            if (text.isNotEmpty()) {
                if (inside) events += A2uiSplitEvent.BlockAppended(text)
                else events += A2uiSplitEvent.Prose(text)
            }
        }
        return events
    }

    /** 流结束收口：扣住的尾巴全部放行（块内 → 追加进 raw 但不闭块 = 半截降级语义由消费方处理） */
    fun close(): List<A2uiSplitEvent> {
        val events = mutableListOf<A2uiSplitEvent>()
        val rest = pending.toString()
        pending.clear()
        if (rest.isEmpty()) return events
        if (inside) {
            events += A2uiSplitEvent.BlockAppended(rest)
        } else if (fenceSkip) {
            // 收尾栅栏未到齐就断流：是栅栏（前缀）就吞掉，不是栅栏原样放行（含前导空白）
            val afterWs = rest.dropWhile { it in " \t\r\n" }
            val stripped = when {
                afterWs.startsWith(FENCE) -> afterWs.removePrefix(FENCE)
                afterWs.length < FENCE.length && FENCE.startsWith(afterWs) -> ""
                else -> rest
            }
            if (stripped.isNotEmpty()) events += A2uiSplitEvent.Prose(stripped)
        } else {
            events += A2uiSplitEvent.Prose(rest)
        }
        return events
    }

    /** 开标签前的正文（剥尾栅栏：```json⏎ / ```⏎ / ```，紧邻才剥） */
    private fun emitProseBefore(events: MutableList<A2uiSplitEvent>, openIdx: Int) {
        var prose = pending.substring(0, openIdx)
        fenceTailRegex.find(prose)?.let { prose = prose.substring(0, it.range.first) }
        if (prose.isNotEmpty()) events += A2uiSplitEvent.Prose(prose)
    }

    /**
     * 块闭后的收尾栅栏：pending = [空白]* + 后续。全空白或栅栏前缀没到齐 → 扣住（false）；
     * 栅栏齐 → 连同前导空白吞掉（true）；不是栅栏 → 放弃吞栅栏（true，照常放行）。
     */
    private fun consumeClosingFence(): Boolean {
        val ws = pending.indexOfFirst { it !in " \t\r\n" }
        if (ws < 0) return false
        val rest = pending.substring(ws)
        if (rest.length < FENCE.length && FENCE.startsWith(rest)) return false
        if (rest.startsWith(FENCE)) {
            pending.delete(0, ws + FENCE.length)
            fenceSkip = false
        } else {
            fenceSkip = false
        }
        return true
    }

    /** text 尾部「是 tag 的真前缀」的最长长度（劈半标签续扫窗口） */
    private fun tagPrefixHold(text: CharSequence, tag: String): Int {
        val max = minOf(tag.length - 1, text.length)
        for (k in max downTo 1) {
            val start = text.length - k
            for (j in 0 until k) {
                if (text[start + j] != tag[j]) break
                if (j == k - 1) return k
            }
        }
        return 0
    }

    private companion object {
        const val FENCE = "```"
        // 尾部紧邻开标签的栅栏行：```json⏎ / ```json ⏎ / ```⏎ / ```（允许行尾空白）
        val fenceTailRegex = Regex("```[a-zA-Z]*[ \\t]*\\n?\\z")
    }
}
