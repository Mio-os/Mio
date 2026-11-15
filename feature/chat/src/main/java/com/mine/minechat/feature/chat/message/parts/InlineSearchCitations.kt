package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.NativeWebSearch

// Render-only projection. Ambiguous or reformatted passages keep their links in the source card.
internal fun List<ChatMessagePart>.withInlineSearchCitations(): List<ChatMessagePart> {
    var startIndex = 0
    var output: MutableList<ChatMessagePart>? = null
    forEachIndexed { index, part ->
        if (part !is ChatMessagePart.WebSearch) return@forEachIndexed
        if (part.report.channel == NativeWebSearch.OPENAI && !part.report.running) {
            val links = mutableMapOf<Int, MutableMap<Int, MutableList<String>>>()
            part.report.citations.forEachIndexed citationLoop@{ number, citation ->
                val quote = citation.quote
                if (quote.isNullOrBlank() || quote.any { it in "[]<>`*_\\\n" }) return@citationLoop
                if (quote.codePointCount(0, quote.length) != (citation.end ?: 0) - (citation.start ?: 0)) return@citationLoop
                val anchor = findInlineAnchor(startIndex, index, quote) ?: return@citationLoop
                links.getOrPut(anchor.first) { mutableMapOf() }.getOrPut(anchor.second) { mutableListOf() }
                    .add("[来源 ${number + 1}](<${citation.url.replace("<", "%3C").replace(">", "%3E")}>)")
            }
            if (links.isNotEmpty()) {
                val rendered = output ?: toMutableList().also { output = it }
                for ((partIndex, positions) in links) {
                    val raw = rendered[partIndex] as ChatMessagePart.Text
                    val text = StringBuilder(raw.content)
                    positions.toSortedMap(reverseOrder()).forEach { (offset, citations) ->
                        text.insert(offset, citations.distinct().joinToString(" ", prefix = " "))
                    }
                    rendered[partIndex] = raw.copy(content = text.toString())
                }
            }
        }
        startIndex = index + 1
    }
    return output ?: this
}

private fun List<ChatMessagePart>.findInlineAnchor(from: Int, until: Int, quote: String): Pair<Int, Int>? {
    var answer: Pair<Int, Int>? = null
    for (i in from until until) {
        val text = (this[i] as? ChatMessagePart.Text)?.content ?: continue
        // Keep Markdown fences, inline code and existing links intact.
        if (text.any { it in "`[]<>" }) continue
        val start = text.indexOf(quote)
        if (start < 0) continue
        if (answer != null || text.indexOf(quote, start + 1) >= 0) return null
        answer = i to (start + quote.length)
    }
    return answer
}
