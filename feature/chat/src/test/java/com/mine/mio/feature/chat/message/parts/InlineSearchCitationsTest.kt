package com.mine.mio.feature.chat.message.parts

import com.mine.mio.feature.chat.pipeline.withInlineSearchCitations
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.WebCitation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class InlineSearchCitationsTest {
    @Test
    fun `引用准确落在原文之后且改写或重复时保留来源卡`() {
        val cite = WebCitation("https://example.com/news", "News", "中🙂。", 0, 3)
        val sources = ChatMessagePart.WebSearch(NativeSearchReport(NativeWebSearch.OPENAI, true, listOf(cite)))
        val body = ChatMessagePart.Text("中🙂。 第二句。")
        val result = listOf(body, sources).withInlineSearchCitations()
        assertEquals("中🙂。 [来源 1](<https://example.com/news>) 第二句。", (result[0] as ChatMessagePart.Text).content)
        assertEquals(sources, result[1])
        val ambiguous = listOf(body.copy(content = "中🙂。中🙂。"), sources)
        assertEquals(ambiguous, ambiguous.withInlineSearchCitations())
    }
}
