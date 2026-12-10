package com.mine.mio.feature.chat.message.parts.a2ui

import com.mine.mio.core.model.A2uiProtocol.CLOSE_TAG
import com.mine.mio.core.model.A2uiProtocol.OPEN_TAG
import com.mine.mio.core.model.ChatMessagePart

// Android 端专属 A2UI 流分裂器（原 core:a2ui，因桌面端直接使用官方 A2UI 1.0 TS SDK，
// 公共无头内核不再承担 A2UI 解析，已整体迁回 Android 聊天展示层）：
// - 哨兵标签可跨 chunk 劈半——「可能是标签前缀」的尾巴扣住不放行，下个 chunk 续扫；
// - 块外正文原样透传（Prose），紧邻标签的 markdown 代码栅栏剥掉（模型爱把块包进 ```json）；
// - 块内全文累计进 raw（含标签本身——BlockClosed 前最后一次 BlockAppended 即闭标签）。

sealed interface A2uiSplitEvent {
    data class Prose(val text: String) : A2uiSplitEvent
    data object BlockOpened : A2uiSplitEvent
    data class BlockAppended(val text: String) : A2uiSplitEvent
    data object BlockClosed : A2uiSplitEvent
}

internal class A2uiStreamSplitter {

    private val pending = StringBuilder()
    private var inside = false
    private var fenceSkip = false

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
        if (fenceSkip && !inside && !consumeClosingFence()) return events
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

    fun close(): List<A2uiSplitEvent> {
        val events = mutableListOf<A2uiSplitEvent>()
        val rest = pending.toString()
        pending.clear()
        if (rest.isEmpty()) return events
        if (inside) {
            events += A2uiSplitEvent.BlockAppended(rest)
        } else if (fenceSkip) {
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

    private fun emitProseBefore(events: MutableList<A2uiSplitEvent>, openIdx: Int) {
        var prose = pending.substring(0, openIdx)
        fenceTailRegex.find(prose)?.let { prose = prose.substring(0, it.range.first) }
        if (prose.isNotEmpty()) events += A2uiSplitEvent.Prose(prose)
    }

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
        val fenceTailRegex = Regex("```[a-zA-Z]*[ \\t]*\\n?\\z")
    }
}

/**
 * Android 展示层统一 A2UI 展开入口：
 * - 不含 `<a2ui-json>` 开标签时零分配直返原列表；
 * - 含开标签的 `Text` 分片按流式语义切为 `Text` + `A2ui` 块（无论来源是 JVM 内核、Rust 内核还是编辑后原文）；
 * - 老库已存的 `ChatMessagePart.A2ui` 原样透传兼容。
 */
internal fun List<ChatMessagePart>.expandA2uiBlocks(): List<ChatMessagePart> {
    if (none { it is ChatMessagePart.Text && it.content.contains(OPEN_TAG) }) return this
    val out = ArrayList<ChatMessagePart>(size + 2)
    for (part in this) {
        if (part !is ChatMessagePart.Text || !part.content.contains(OPEN_TAG)) {
            out += part
            continue
        }
        val splitter = A2uiStreamSplitter()
        val prose = StringBuilder()
        val blockRaw = StringBuilder()
        var inBlock = false
        fun flushProse() {
            if (prose.isNotEmpty()) {
                out += ChatMessagePart.Text(prose.toString())
                prose.setLength(0)
            }
        }
        fun flushBlock() {
            if (inBlock) {
                out += ChatMessagePart.A2ui(blockRaw.toString())
                blockRaw.setLength(0)
                inBlock = false
            }
        }
        val events = splitter.feed(part.content) + splitter.close()
        for (event in events) when (event) {
            is A2uiSplitEvent.Prose -> {
                flushBlock()
                prose.append(event.text)
            }
            A2uiSplitEvent.BlockOpened -> {
                flushProse()
                flushBlock()
                inBlock = true
                blockRaw.append(OPEN_TAG)
            }
            is A2uiSplitEvent.BlockAppended -> if (inBlock) blockRaw.append(event.text)
            A2uiSplitEvent.BlockClosed -> flushBlock()
        }
        flushBlock()
        flushProse()
    }
    return out
}
