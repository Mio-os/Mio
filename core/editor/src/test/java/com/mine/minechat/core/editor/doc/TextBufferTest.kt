package com.mine.minechat.core.editor.doc

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

// TextBuffer：间隙缓冲的正确性（插入/删除/取片段/整篇物化）
class TextBufferTest {

    @Test
    fun `空串起步可以插入`() {
        val b = TextBuffer("")
        b.insert(0, "hello")
        assertEquals("hello", b.text())
        assertEquals(5, b.length)
    }

    @Test
    fun `中间插入与跨洞读取`() {
        val b = TextBuffer("HelloWorld")
        b.insert(5, "-")
        assertEquals("Hello-World", b.text())
        assertEquals('-', b.charAt(5))
        assertEquals('W', b.charAt(6))
    }

    @Test
    fun `删除不移数据且长度正确`() {
        val b = TextBuffer("abcdef")
        b.delete(2, 3)
        assertEquals("abf", b.text())
        assertEquals(3, b.length)
    }

    @Test
    fun `在洞前后反复编辑保持正确`() {
        val b = TextBuffer("0123456789")
        b.insert(5, "X")
        b.delete(0, 2)
        b.insert(b.length, "Y")
        b.insert(0, "Z")
        assertEquals("Z234X56789Y", b.text())
    }

    @Test
    fun `片段读取越界抛异常`() {
        val b = TextBuffer("abc")
        val thrown = runCatching { b.substring(0, 10) }.exceptionOrNull()
        assertTrue(thrown is IndexOutOfBoundsException, "期望越界异常，实际 $thrown")
    }

    @Test
    fun `indexOf 跨越洞正确`() {
        val b = TextBuffer("a\nb\nc")
        assertEquals(1, b.indexOf('\n', 0))
        assertEquals(3, b.indexOf('\n', 2))
        assertEquals(-1, b.indexOf('\n', 4))
        // 制造洞后再查：插到下标 2 之后文本 = "a\nXXb\nc"，第二个换行在下标 5
        b.insert(2, "XX")
        assertEquals("a\nXXb\nc", b.text())
        assertEquals(5, b.indexOf('\n', 2))
    }

    // 随机对拍：与朴素 StringBuilder 实现逐字一致
    @Test
    fun `随机编辑与朴素实现一致`() {
        val rnd = Random(20261114)
        val buf = TextBuffer("start")
        val naive = StringBuilder("start")
        repeat(500) {
            val insert = rnd.nextBoolean() || naive.isEmpty()
            if (insert) {
                val at = rnd.nextInt(naive.length + 1)
                val text = (1..rnd.nextInt(1, 4)).map { ('a'..'z').random(rnd) }.joinToString("")
                buf.insert(at, text)
                naive.insert(at, text)
            } else {
                val at = rnd.nextInt(naive.length)
                val len = rnd.nextInt(1, minOf(4, naive.length - at) + 1)
                buf.delete(at, len)
                naive.delete(at, at + len)
            }
            assertEquals(naive.toString(), buf.text())
        }
    }
}
