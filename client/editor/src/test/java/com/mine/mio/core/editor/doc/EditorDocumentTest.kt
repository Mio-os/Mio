package com.mine.mio.core.editor.doc

import androidx.compose.runtime.snapshots.Snapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 文档模型：行读 / 块切分 / 编辑 / 撤销重做 / 脏标记
class EditorDocumentTest {

    @Test
    fun `行数与行文本`() {
        val doc = EditorDocument.of("aa\nbb\ncc")
        assertEquals(3, doc.lineCount)
        assertEquals("aa", doc.lineText(0))
        assertEquals("bb", doc.lineText(1))
        assertEquals("cc", doc.lineText(2))
    }

    @Test
    fun `以换行结尾时保留空末行`() {
        val doc = EditorDocument.of("a\n")
        assertEquals(2, doc.lineCount)
        assertEquals("a", doc.lineText(0))
        assertEquals("", doc.lineText(1))
    }

    @Test
    fun `空文档也有一行`() {
        val doc = EditorDocument.of("")
        assertEquals(1, doc.lineCount)
        assertEquals("", doc.lineText(0))
    }

    @Test
    fun `块切分覆盖全部行`() {
        val text = (0 until 100).joinToString("\n") { "line$it" }
        val doc = EditorDocument.of(text, blockLines = 40)
        assertEquals(3, doc.blockCount)
        assertEquals(0..39, doc.blockRange(0))
        assertEquals(40..79, doc.blockRange(1))
        assertEquals(80..99, doc.blockRange(2))
        assertEquals(IntRange.EMPTY, doc.blockRange(3))
    }

    @Test
    fun `行区间取文本含换行`() {
        val doc = EditorDocument.of("a\nb\nc\n", blockLines = 2)
        assertEquals("a\nb\n", doc.textOfLines(0, 1))
        assertEquals("c\n", doc.textOfLines(2, 2))
    }

    @Test
    fun `插入后行数与文本同步`() {
        val doc = EditorDocument.of("ab")
        doc.replace(start = 2, removed = 0, inserted = "\nc")
        assertEquals("ab\nc", doc.text())
        assertEquals(2, doc.lineCount)
    }

    @Test
    fun `整块替换改行数`() {
        val doc = EditorDocument.of("aa\nbb\ncc", blockLines = 2)
        // 把前两块（aa,bb）换成三行
        doc.replaceBlock(fromLine = 0, toLine = 1, newBlockText = "x1\nx2\nx3\n")
        assertEquals("x1\nx2\nx3\ncc", doc.text())
        assertEquals(4, doc.lineCount)
    }

    @Test
    fun `撤销重做可逆`() {
        val doc = EditorDocument.of("hello")
        doc.replace(0, 5, "world")
        assertEquals("world", doc.text())
        doc.undo()
        assertEquals("hello", doc.text())
        doc.redo()
        assertEquals("world", doc.text())
    }

    @Test
    fun `多步撤销逐步回退`() {
        val doc = EditorDocument.of("a")
        doc.replace(1, 0, "b")
        doc.replace(2, 0, "c")
        assertEquals("abc", doc.text())
        doc.undo()
        assertEquals("ab", doc.text())
        doc.undo()
        assertEquals("a", doc.text())
        assertFalse(doc.canUndo)
    }

    @Test
    fun `新编辑清空重做栈`() {
        val doc = EditorDocument.of("a")
        doc.replace(1, 0, "b")
        doc.undo()
        assertTrue(doc.canRedo)
        doc.replace(1, 0, "z")
        assertFalse(doc.canRedo)
        assertEquals("az", doc.text())
    }

    @Test
    fun `空操作不入撤销栈`() {
        val doc = EditorDocument.of("abc")
        doc.replace(1, 0, "")
        assertFalse(doc.canUndo)
        assertEquals("abc", doc.text())
    }

    @Test
    fun `修订号随编辑递增`() {
        val doc = EditorDocument.of("a")
        val r0 = doc.revision
        doc.replace(1, 0, "b")
        assertTrue(doc.revision > r0)
    }

    @Test
    fun `脏标记语义`() {
        val doc = EditorDocument.of("a")
        assertFalse(doc.dirty)
        doc.replace(1, 0, "b")
        assertTrue(doc.dirty)
        doc.markSaved()
        assertFalse(doc.dirty)
    }

    @Test
    fun `超界替换被安全钳制`() {
        val doc = EditorDocument.of("abc")
        // start 超尾、removed 超长都不该抛
        doc.replace(999, 999, "x")
        assertEquals("abcx", doc.text())
    }

    // 随机对拍：随机编辑 + 偶尔撤销，行读视图必须与朴素实现一致
    // ── 块回灌不吞输入：块尾空行、删换行都得如实落到文档 ──

    @Test
    fun `块替换保留块尾多个空行`() {
        val doc = EditorDocument.of("aa\nbb\ncc", blockLines = 2)
        // 用户在第一块末尾连敲两个回车：两个空行都必须留下，不能被"归一化"吞成一个
        doc.replaceBlock(fromLine = 0, toLine = 1, newBlockText = "aa\nbb\n\n\n")
        assertEquals("aa\nbb\n\n\ncc", doc.text())
    }

    @Test
    fun `块替换允许删掉块尾换行以接上下一行`() {
        val doc = EditorDocument.of("aa\nbb\ncc", blockLines = 2)
        // 用户删掉块尾换行 = 明确表示要把下一行接上来，不能强行补回换行
        doc.replaceBlock(fromLine = 0, toLine = 1, newBlockText = "aa\nbb")
        assertEquals("aa\nbbcc", doc.text())
        assertEquals(2, doc.lineCount)
    }

    @Test
    fun `整块清空只删本块内容不波及下一块`() {
        val doc = EditorDocument.of("aa\nbb\ncc\ndd", blockLines = 2)
        // 用户全选第一块内容并删除
        doc.replaceBlock(fromLine = 0, toLine = 1, newBlockText = "")
        assertEquals("cc\ndd", doc.text())
        assertEquals(2, doc.lineCount)
    }

    @Test
    fun `revision 作为 Compose Snapshot 状态可被观测且随编辑撤销重做递增`() {
        val doc = EditorDocument.of("line0")
        val observedReads = mutableListOf<Any>()
        val r0 = Snapshot.observe(readObserver = { observedReads += it }) { doc.revision }
        assertTrue(observedReads.isNotEmpty(), "EditorDocument.revision must be backed by Compose Snapshot state")

        // 反例：空操作不递增加修订号
        doc.replace(0, 0, "")
        assertEquals(r0, doc.revision)

        // 正例：replace / replaceBlock / undo / redo 均单调递增 revision
        doc.replace(5, 0, "\nline1")
        val r1 = doc.revision
        assertTrue(r1 > r0)

        doc.replaceBlock(0, 1, "line0\nline1\nline2")
        val r2 = doc.revision
        assertTrue(r2 > r1)

        doc.undo()
        val r3 = doc.revision
        assertTrue(r3 > r2)

        doc.redo()
        assertTrue(doc.revision > r3)
    }

    @Test
    fun `满块跨行溢出后 blockAndLocalOffset 精确移交至下一块且不丢行`() {
        val fortyLines = (0 until 40).joinToString("\n") { "line$it" }
        val doc = EditorDocument.of(fortyLines, blockLines = 40)
        assertEquals(1, doc.blockCount)
        assertEquals(40, doc.lineCount)

        // 在第 40 行末尾敲回车跨入第 2 块
        val updatedBlock0 = "$fortyLines\n"
        val revBefore = doc.revision
        doc.replaceBlock(0, 39, updatedBlock0)
        assertTrue(doc.revision > revBefore)
        assertEquals(41, doc.lineCount)
        assertEquals(2, doc.blockCount)
        assertEquals(0..39, doc.blockRange(0))
        assertEquals(40..40, doc.blockRange(1))
        assertEquals(1 to 0, doc.blockAndLocalOffset(updatedBlock0.length))

        // 在第 2 块首行追加文本，全文无损保留全部 41 行
        doc.replaceBlock(40, 40, "line40")
        assertEquals("line40", doc.lineText(40))
        assertEquals(41, doc.lineCount)
    }
}
