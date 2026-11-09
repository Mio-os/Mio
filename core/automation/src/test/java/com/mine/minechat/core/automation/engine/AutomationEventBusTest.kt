package com.mine.minechat.core.automation.engine

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 事件总线契约（2026-11-09 D1 接活）：订阅/全订阅/载荷透传/退订。
class AutomationEventBusTest {

    @Test
    fun `指定事件集订阅按名收`() = runBlocking {
        val bus = AutomationEventBus()
        val received = mutableListOf<Pair<String, String?>>()
        bus.subscribe(setOf("a")) { e, p -> received += e to p }
        bus.emit("a", "sid-1")
        bus.emit("b", "sid-2")
        withTimeout(1_000) { while (received.size < 1) kotlinx.coroutines.delay(10) }
        assertEquals(listOf("a" to "sid-1"), received, "只收订阅的事件，载荷透传")
    }

    @Test
    fun `全订阅收一切事件`() = runBlocking {
        val bus = AutomationEventBus()
        val received = mutableListOf<Pair<String, String?>>()
        bus.subscribeAll { e, p -> received += e to p }
        bus.emit("x", null)
        bus.emit("y", "p")
        withTimeout(1_000) { while (received.size < 2) kotlinx.coroutines.delay(10) }
        assertEquals(setOf("x" to null, "y" to "p"), received.toSet(), "全订阅无差别收")
    }

    @Test
    fun `退订后不再收`() = runBlocking {
        val bus = AutomationEventBus()
        val received = mutableListOf<String>()
        val handler: (String, String?) -> Unit = { e, _ -> received += e }
        bus.subscribeAll(handler)
        bus.emit("x")
        withTimeout(1_000) { while (received.size < 1) kotlinx.coroutines.delay(10) }
        bus.unsubscribe(handler)
        bus.emit("y")
        kotlinx.coroutines.delay(100)
        assertTrue(received == listOf("x"), "退订后事件不再达")
    }
}
