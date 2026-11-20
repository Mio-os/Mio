package com.mine.minechat.core.automation.engine

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AutomationEventBusTest {

    @Test
    fun `全订阅收一切事件`() = runBlocking {
        val bus = AutomationEventBus()
        val received = Channel<Pair<String, String?>>(2)
        bus.subscribeAll { event, payload -> received.trySend(event to payload) }
        bus.emit("x", null)
        bus.emit("y", "p")
        val events = withTimeout(1_000) { listOf(received.receive(), received.receive()) }
        assertEquals(setOf("x" to null, "y" to "p"), events.toSet())
    }
}
