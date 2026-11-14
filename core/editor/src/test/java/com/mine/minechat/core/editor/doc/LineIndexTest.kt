package com.mine.minechat.core.editor.doc

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.random.Random

// 行索引：增量维护必须与「朴素全量重建」逐项一致。
// 这是整份文本模型里最容易写错的地方（区间边界、删行、增行、首尾），所以用随机对拍钉死。
class LineIndexTest {

    // 朴素参考实现：直接从文本重建全部行起点
    private fun naiveStarts(text: String): List<Int> {
        val out = mutableListOf(0)
        text.forEachIndexed { i, c -> if (c == '\n') out += i + 1 }
        return out
    }

    private fun build(text: String): LineIndex {
        val idx = LineIndex()
        idx.rebuild({ text[it] }, text.length)
        return idx
    }

    private fun assertSame(idx: LineIndex, text: String) {
        val expected = naiveStarts(text)
        assertEquals(expected.size, idx.size, "行数不符，文本=${text.take(80)}")
        expected.forEachIndexed { line, start ->
            assertEquals(start, idx.start(line), "第 $line 行起点不符，文本=${text.take(80)}")
        }
    }

    @Test
    fun `空文本有一行`() {
        val idx = build("")
        assertEquals(1, idx.size)
        assertEquals(0, idx.start(0))
    }

    @Test
    fun `多行起点正确`() {
        val idx = build("ab\ncd\n\nef")
        assertEquals(listOf(0, 3, 6, 7), (0 until idx.size).map { idx.start(it) })
    }

    @Test
    fun `lineOf 定位`() {
        val text = "ab\ncd\n\nef"
        val idx = build(text)
        assertEquals(0, idx.lineOf(0))
        assertEquals(0, idx.lineOf(2))
        assertEquals(1, idx.lineOf(3))
        assertEquals(1, idx.lineOf(5))
        assertEquals(2, idx.lineOf(6))
        assertEquals(3, idx.lineOf(7))
    }

    @Test
    fun `插入换行新增一行`() {
        val before = "abc"
        val idx = build(before)
        val after = "ab\nc"
        idx.applyEdit(start = 2, removedLen = 0, insertedLen = 1, charAt = { after[it] }, length = after.length)
        assertSame(idx, after)
    }

    @Test
    fun `删除换行合并行`() {
        val before = "ab\ncd"
        val idx = build(before)
        val after = "abcd"
        idx.applyEdit(start = 2, removedLen = 1, insertedLen = 0, charAt = { after[it] }, length = after.length)
        assertSame(idx, after)
    }

    @Test
    fun `文件末尾追加换行`() {
        val before = "abc"
        val idx = build(before)
        val after = "abc\n"
        idx.applyEdit(start = 3, removedLen = 0, insertedLen = 1, charAt = { after[it] }, length = after.length)
        assertSame(idx, after)
    }

    @Test
    fun `整块替换多行变多行`() {
        val before = "aa\nbb\ncc\ndd"
        val idx = build(before)
        val after = "aa\nb1\nb2\nb3\ncc\ndd"
        // 把 "bb\n" 换成 "b1\nb2\nb3\n"
        idx.applyEdit(start = 3, removedLen = 3, insertedLen = 9, charAt = { after[it] }, length = after.length)
        assertSame(idx, after)
    }

    // 随机对拍：随机位置的插入/删除后，索引必须与全量重建一致
    @Test
    fun `随机编辑后索引与全量重建一致`() {
        val rnd = Random(20261114)
        val sb = StringBuilder("line0\n")
        var idx = build(sb.toString())
        val alphabet = listOf('a', 'b', 'c', '\n', '\n', 'x')
        repeat(400) {
            val insert = rnd.nextInt(100) < 60 || sb.isEmpty()
            if (insert) {
                val at = rnd.nextInt(sb.length + 1)
                val text = (1..rnd.nextInt(1, 5)).map { alphabet.random(rnd) }.joinToString("")
                sb.insert(at, text)
                idx.applyEdit(at, 0, text.length, { sb[it] }, sb.length)
            } else {
                val at = rnd.nextInt(sb.length)
                val len = rnd.nextInt(1, minOf(6, sb.length - at) + 1)
                sb.delete(at, at + len)
                idx.applyEdit(at, len, 0, { sb[it] }, sb.length)
            }
            assertSame(idx, sb.toString())
        }
    }
}
