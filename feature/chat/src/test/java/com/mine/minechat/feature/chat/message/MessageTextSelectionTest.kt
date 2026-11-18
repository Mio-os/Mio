package com.mine.minechat.feature.chat.message

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MessageTextSelectionTest {
    @Test
    fun `copy selected joins displayed blocks and ignores an empty selection`() {
        assertEquals("one\ntwo", selectedMessageText(listOf(AnnotatedString("one"), AnnotatedString("two"))))
        assertNull(selectedMessageText(listOf(AnnotatedString(""))))
    }

    @Test
    fun `copy selected restores the original reasoning separator`() {
        val parts = listOf(AnnotatedString("paragraph"), fragment("continued", separator = "\r\n"))
        assertEquals("paragraph\r\ncontinued", selectedMessageText(parts))
    }

    @Test
    fun `selection across a soft wrap does not add a newline`() {
        val left = AnnotatedString("首段保留的字")
        val right = fragment("和下一行", separator = "")
        assertEquals("首段保留的字和下一行", reasoningSelectionText(listOf(left, right)))
    }

    @Test
    fun `selection preserves embedded blank lines and original CRLF`() {
        val parts = listOf(
            AnnotatedString("paragraph"),
            fragment("\r\ncontinued", separator = "\r\n"),
            AnnotatedString("another message part"),
        )
        assertEquals("paragraph\r\n\r\ncontinued\nanother message part", reasoningSelectionText(parts))
    }

    @Test
    fun `a selection beginning within a fragment does not copy its preceding separator`() {
        val fragments = listOf(fragment("selected suffix", separator = "\r\n"), AnnotatedString("next"))
        assertNull(reasoningSelectionText(fragments))
    }

    private fun fragment(value: String, separator: String): AnnotatedString = buildAnnotatedString {
        append(value)
        addStringAnnotation(ReasoningSeparator, separator, 0, length)
    }
}
