package com.mine.minechat.core.memory.store

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** 文件名规范化契约（四元组模型：name 是平名字，非法一律 null）。 */
class MemoryPathTest {

    @Test
    fun `合法名字原样通过（中文主题词）`() {
        assertEquals("饮食", normalizeMemoryName("饮食"))
        assertEquals("剧情主线", normalizeMemoryName("剧情主线"))
        assertEquals("frontend", normalizeMemoryName("frontend"))
    }

    @Test
    fun `首尾空白容忍`() {
        assertEquals("本局约定", normalizeMemoryName("  本局约定  "))
    }

    @Test
    fun `路径分隔符与非法标点拒`() {
        assertNull(normalizeMemoryName("topics/food"))
        assertNull(normalizeMemoryName("topics\\food"))
        assertNull(normalizeMemoryName("a*b"))
        assertNull(normalizeMemoryName("a?b"))
        assertNull(normalizeMemoryName("a|b"))
    }

    @Test
    fun `控制字符与点开头拒`() {
        assertNull(normalizeMemoryName("fo\u0000od"))
        assertNull(normalizeMemoryName(".hidden"))
        assertNull(normalizeMemoryName(""))
        assertNull(normalizeMemoryName("   "))
    }

    @Test
    fun `超长名字拒`() {
        assertNull(normalizeMemoryName("a".repeat(41)))
        assertEquals(40, normalizeMemoryName("a".repeat(40))?.length)
    }
}
