package com.mine.mio.core.domain.context

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole

// 从历史消息正文抽取出的 Markdown 代码块（1-based 索引，供零重吐导出文件工具按块精准落盘）。
data class ExtractedCodeBlock(
    val index: Int,
    val language: String,
    val content: String,
)

// 无损上下文视图纯函数投影器与文本抽取器：
// 在不篡改 Room 原始消息树的前提下，按 ContextViewState 计算送往模型的有效消息序列。
object ContextViewProjector {

    private val FENCE_OPEN = Regex("^(`{3,}|~{3,})([^`~\\r\\n]*)$")

    fun project(window: List<ChatMessage>, view: ContextViewState): List<ChatMessage> {
        if (window.isEmpty() || (view.hiddenIds.isEmpty() && view.collapsedSpans.isEmpty())) {
            return window
        }
        val indexById = HashMap<String, Int>(window.size)
        window.forEachIndexed { idx, msg -> indexById[msg.id] = idx }

        // 解析仍在当前窗口内的有效折叠区间（忽略含钉选消息或锚点已不在窗口内的失效区间）。
        data class ResolvedSpan(val start: Int, val end: Int, val span: ContextCollapseSpan)
        val spans = view.collapsedSpans.mapNotNull { span ->
            val s = indexById[span.fromMessageId] ?: return@mapNotNull null
            val e = indexById[span.toMessageId] ?: return@mapNotNull null
            if (s > e) return@mapNotNull null
            if ((s..e).any { window[it].id in view.pinnedIds }) return@mapNotNull null
            ResolvedSpan(s, e, span)
        }.sortedBy { it.start }

        val out = ArrayList<ChatMessage>(window.size)
        var cursor = 0
        var spanIdx = 0
        while (cursor < window.size) {
            while (spanIdx < spans.size && spans[spanIdx].start < cursor) spanIdx++
            val activeSpan = spans.getOrNull(spanIdx)?.takeIf { it.start == cursor }
            if (activeSpan != null) {
                val count = activeSpan.end - activeSpan.start + 1
                val header = "[已折叠上下文 ${activeSpan.span.fromMessageId}..${activeSpan.span.toMessageId}（共 $count 条，原始记录未删，可按需还原或回读）]"
                val body = activeSpan.span.summary.trim()
                val text = if (body.isEmpty()) header else "$header\n$body"
                out.add(
                    ChatMessage(
                        id = "ctx-collapse:${activeSpan.span.id}",
                        role = ChatRole.Assistant,
                        parts = listOf(ChatMessagePart.Text(text)),
                    ),
                )
                cursor = activeSpan.end + 1
                spanIdx++
            } else {
                val msg = window[cursor]
                // 钉选消息优先级高于隐藏标记，始终保留在模型视野内。
                if (msg.id in view.pinnedIds || msg.id !in view.hiddenIds) {
                    out.add(msg)
                }
                cursor++
            }
        }
        return out
    }

    fun plainTextOf(message: ChatMessage): String = buildString {
        message.parts.forEach { part ->
            when (part) {
                is ChatMessagePart.Text -> if (part.content.isNotEmpty()) {
                    if (isNotEmpty()) append('\n')
                    append(part.content)
                }
                is ChatMessagePart.Summary -> if (part.content.isNotEmpty()) {
                    if (isNotEmpty()) append('\n')
                    append(part.content)
                }
                else -> Unit
            }
        }
    }

    // 抽取 Markdown 围栏代码块（支持 ``` 与 ~~~，自动匹配等长或更长闭合围栏，1-based 序号）。
    fun extractCodeBlocks(text: String): List<ExtractedCodeBlock> {
        if (text.isEmpty()) return emptyList()
        val lines = text.replace("\r\n", "\n").split('\n')
        val blocks = mutableListOf<ExtractedCodeBlock>()
        var fenceChar: Char? = null
        var fenceLen = 0
        var lang = ""
        val buf = StringBuilder()

        for (line in lines) {
            val trimmed = line.trimStart()
            if (fenceChar == null) {
                val m = FENCE_OPEN.matchEntire(trimmed)
                if (m != null) {
                    val marker = m.groupValues[1]
                    fenceChar = marker[0]
                    fenceLen = marker.length
                    lang = m.groupValues[2].trim()
                    buf.clear()
                }
            } else {
                val closing = trimmed.isNotEmpty() &&
                    trimmed.all { it == fenceChar || it == ' ' || it == '\t' } &&
                    trimmed.trimEnd().length >= fenceLen &&
                    trimmed.trimEnd().all { it == fenceChar }
                if (closing) {
                    blocks.add(ExtractedCodeBlock(blocks.size + 1, lang, buf.toString()))
                    fenceChar = null
                    fenceLen = 0
                    lang = ""
                    buf.clear()
                } else {
                    if (buf.isNotEmpty()) buf.append('\n')
                    buf.append(line)
                }
            }
        }
        return blocks
    }

    // 1-based 闭区间行切片（任一端为 null 表示不限制）。
    fun extractLineRange(text: String, startLine: Int?, endLine: Int?): String {
        if (startLine == null && endLine == null) return text
        val lines = text.replace("\r\n", "\n").split('\n')
        if (lines.isEmpty()) return ""
        val from = ((startLine ?: 1) - 1).coerceIn(0, lines.size)
        val to = (endLine ?: lines.size).coerceIn(from, lines.size)
        return lines.subList(from, to).joinToString("\n")
    }
}
