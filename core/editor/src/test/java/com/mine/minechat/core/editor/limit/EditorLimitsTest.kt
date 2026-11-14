package com.mine.minechat.core.editor.limit

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 容量策略：三档降级判定（可编辑 → 只读 → 外部打开）
class EditorLimitsTest {

    private val heap192 = 192L * 1024 * 1024
    private val heap256 = 256L * 1024 * 1024
    private val heap512 = 512L * 1024 * 1024

    private fun mb(n: Long) = n * 1024 * 1024

    @Test
    fun `可编辑上限随堆变化并落在钳制区间`() {
        val low = EditorLimits.editableBytes(heap192)
        val mid = EditorLimits.editableBytes(heap256)
        val high = EditorLimits.editableBytes(heap512)
        // 堆越大给得越多
        assertTrue(low <= mid, "192MB 堆上限应 <= 256MB 堆")
        assertTrue(mid <= high, "256MB 堆上限应 <= 512MB 堆")
        // 上下钳制生效
        (listOf(low, mid, high)).forEach {
            assertTrue(it >= EditorLimits.MIN_EDITABLE_BYTES, "不得低于下限")
            assertTrue(it <= EditorLimits.MAX_EDITABLE_BYTES, "不得高于上限")
        }
    }

    @Test
    fun `极小堆仍保底 8MB`() {
        assertEquals(EditorLimits.MIN_EDITABLE_BYTES, EditorLimits.editableBytes(16L * 1024 * 1024))
    }

    @Test
    fun `超大堆被 64MB 钳住`() {
        assertEquals(EditorLimits.MAX_EDITABLE_BYTES, EditorLimits.editableBytes(4096L * 1024 * 1024))
    }

    @Test
    fun `小文件可编辑`() {
        assertEquals(OpenPolicy.Editable, EditorLimits.policyFor(mb(1), heap256))
        assertEquals(OpenPolicy.Editable, EditorLimits.policyFor(mb(10), heap256))
    }

    @Test
    fun `超过可编辑上限降为只读`() {
        val cap = EditorLimits.editableBytes(heap256)
        assertEquals(OpenPolicy.ReadOnly, EditorLimits.policyFor(cap + 1, heap256))
        // 100MB 仍在只读档内
        assertEquals(OpenPolicy.ReadOnly, EditorLimits.policyFor(mb(100), heap256))
    }

    @Test
    fun `超过只读上限转外部打开`() {
        assertEquals(OpenPolicy.ExternalOnly, EditorLimits.policyFor(EditorLimits.MAX_READONLY_BYTES + 1, heap256))
        assertEquals(OpenPolicy.ExternalOnly, EditorLimits.policyFor(mb(500), heap256))
    }

    @Test
    fun `同一文件在低端机上降档而在高端机上可编辑`() {
        val file = mb(20)
        // 192MB 堆：可编辑约 30MB → 20MB 仍可编辑
        assertEquals(OpenPolicy.Editable, EditorLimits.policyFor(file, heap192))
        // 16MB 极小堆：可编辑只有 8MB → 同一文件降为只读
        assertEquals(OpenPolicy.ReadOnly, EditorLimits.policyFor(file, 16L * 1024 * 1024))
    }

    @Test
    fun `大文件默认关自动换行`() {
        assertTrue(!EditorLimits.wrapOffByDefault(100L * 1024), "小文件应默认开换行")
        assertTrue(EditorLimits.wrapOffByDefault(mb(2)), "大文件应默认关换行")
    }
}
