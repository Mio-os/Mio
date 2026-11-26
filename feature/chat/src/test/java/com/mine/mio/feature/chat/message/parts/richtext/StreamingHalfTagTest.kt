package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.contentui.document.holdTrailingHalfTag
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// holdTrailingHalfTag 的单测：尾部半截标签截断、完整标签不动、合法尾文本（裸 <、数学比较、中文）不误伤。
class StreamingHalfTagTest {

    @Test
    fun `尾部标签形碎片截断`() {
        assertEquals("hello ", holdTrailingHalfTag("hello <span style=\"color:red"))
        assertEquals("正文", holdTrailingHalfTag("正文<details open"))
        assertEquals("x", holdTrailingHalfTag("x</span"))
        assertEquals("c", holdTrailingHalfTag("c<!-- 注释"))
        assertEquals("a <div b> c ", holdTrailingHalfTag("a <div b> c <span x"))
    }

    @Test
    fun `完整标签不截`() {
        val done = "a <span style=\"color:red\">red</span> b"
        assertEquals(done, holdTrailingHalfTag(done))
        val opened = "a <details open>"
        assertEquals(opened, holdTrailingHalfTag(opened))
        val closed = "tail <details open></details>"
        assertEquals(closed, holdTrailingHalfTag(closed))
    }

    @Test
    fun `合法尾文本不误伤`() {
        assertEquals("a < b", holdTrailingHalfTag("a < b"))
        assertEquals("price <", holdTrailingHalfTag("price <"))
        assertEquals("看 <中文", holdTrailingHalfTag("看 <中文"))
        assertEquals("1 < 2 且 x <", holdTrailingHalfTag("1 < 2 且 x <"))
        assertEquals("", holdTrailingHalfTag(""))
    }
}
