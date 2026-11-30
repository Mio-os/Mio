package com.mine.mio.core.domain.tool

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 揭示注册表单测：会话隔离、跨 run 存活、双层封顶、clear 随清、空键不记。
class ToolRevealRegistryTest {

    @Test
    fun `命中记入会话激活集且跨读存活`() {
        val registry = ToolRevealRegistry()
        registry.reveal("s1", listOf("moegirl_search", "moegirl_page"))
        assertEquals(setOf("moegirl_search", "moegirl_page"), registry.revealed("s1"))
        // 无失效语义：第二次读仍在（跨 run 声明保持——历史回放里调过的工具名继续声明）
        assertEquals(setOf("moegirl_search", "moegirl_page"), registry.revealed("s1"))
    }

    @Test
    fun `会话隔离与未命中空集`() {
        val registry = ToolRevealRegistry()
        registry.reveal("s1", listOf("a"))
        assertEquals(setOf("a"), registry.revealed("s1"))
        assertTrue(registry.revealed("s2").isEmpty(), "激活集按会话隔离")
        assertTrue(registry.revealed("").isEmpty(), "空会话键恒空集")
    }

    @Test
    fun `空键与空名单不记`() {
        val registry = ToolRevealRegistry()
        registry.reveal("", listOf("a"))
        registry.reveal("s1", emptyList())
        assertTrue(registry.revealed("s1").isEmpty())
    }

    @Test
    fun `每会话激活名超封顶掐最旧`() {
        val registry = ToolRevealRegistry(maxNamesPerSession = 3)
        registry.reveal("s1", listOf("a", "b", "c"))
        registry.reveal("s1", listOf("d"))
        assertEquals(setOf("b", "c", "d"), registry.revealed("s1"), "封顶 3：最旧的 a 被掐")
    }

    @Test
    fun `会话数超封顶逐出最旧会话`() {
        val registry = ToolRevealRegistry(maxSessions = 2)
        registry.reveal("s1", listOf("a"))
        registry.reveal("s2", listOf("b"))
        registry.reveal("s3", listOf("c"))
        assertTrue(registry.revealed("s1").isEmpty(), "LRU 封顶 2：最旧的 s1 被逐出（重搜一次即回，无害）")
        assertEquals(setOf("b"), registry.revealed("s2"))
        assertEquals(setOf("c"), registry.revealed("s3"))
    }

    @Test
    fun `clear随清会话激活集`() {
        val registry = ToolRevealRegistry()
        registry.reveal("s1", listOf("a"))
        registry.clear("s1")
        assertTrue(registry.revealed("s1").isEmpty())
        registry.clear("unknown") // 未命中静默
    }

    @Test
    fun `revealed保留首次揭示顺序且重复揭示不移位`() {
        val registry = ToolRevealRegistry()
        registry.reveal("s1", listOf("z_tool", "m_tool"))
        registry.reveal("s1", listOf("a_tool", "z_tool"))
        assertEquals(listOf("z_tool", "m_tool", "a_tool"), registry.revealed("s1").toList())
    }
}
