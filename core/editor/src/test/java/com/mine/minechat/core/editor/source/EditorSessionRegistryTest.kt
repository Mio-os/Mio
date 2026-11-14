package com.mine.minechat.core.editor.source

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

// 编辑会话注册表契约：幂等查询 / 显式移除 / 按宿主清理。
// 这三条都是「跨 Entry 取同一份源」的前提，任何一条退化都会导致编辑器静默取不到源，
// 或拿着已销毁宿主的 VM 继续写 —— 故用单测钉死。
class EditorSessionRegistryTest {

    private class FakeSource(var value: String) : EditorSource {
        override val text: Flow<String> = flowOf(value)
        override fun currentText(): String = value
        override fun updateText(text: String) { value = text }
    }

    @Test
    fun `register then get returns the same instance`() {
        val registry = EditorSessionRegistry()
        val source = FakeSource("a")
        registry.register("s1", source)
        assertSame(source, registry.get("s1"))
    }

    @Test
    fun `get is idempotent - repeated reads keep returning the source`() {
        // Activity 重建后编辑器会重新组合并再次 get：消费式 take 语义会让第二次取不到
        val registry = EditorSessionRegistry()
        val source = FakeSource("a")
        registry.register("s1", source)
        assertSame(source, registry.get("s1"))
        assertSame(source, registry.get("s1"))
        assertEquals(1, registry.size())
    }

    @Test
    fun `get on unknown session returns null`() {
        assertNull(EditorSessionRegistry().get("nope"))
    }

    @Test
    fun `remove drops only the target session`() {
        val registry = EditorSessionRegistry()
        registry.register("s1", FakeSource("a"))
        registry.register("s2", FakeSource("b"))
        registry.remove("s1")
        assertNull(registry.get("s1"))
        assertEquals(1, registry.size())
    }

    @Test
    fun `removeByHost drops every session created by that host`() {
        // 宿主 Entry 被 Pop ⇒ 它名下的会话必须全部失效，否则编辑器会写已销毁的 VM
        val registry = EditorSessionRegistry()
        val host = Any()
        registry.register("s1", FakeSource("a"), hostKey = host)
        registry.register("s2", FakeSource("b"), hostKey = host)
        registry.register("s3", FakeSource("c"), hostKey = Any())
        registry.removeByHost(host)
        assertNull(registry.get("s1"))
        assertNull(registry.get("s2"))
        assertEquals(1, registry.size())
    }

    @Test
    fun `re-register same session id replaces the source`() {
        // 同一字段重复放大：新源覆盖旧源，不累积
        val registry = EditorSessionRegistry()
        registry.register("s1", FakeSource("old"))
        val fresh = FakeSource("new")
        registry.register("s1", fresh)
        assertSame(fresh, registry.get("s1"))
        assertEquals(1, registry.size())
    }
}
