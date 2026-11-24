package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginDirectedEvent
import com.mine.mio.core.domain.tool.PluginRuntimeAdapter
import com.mine.mio.core.domain.tool.PluginRuntimeDescriptor
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginRuntimeEventTypes
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.FakeAssistants
import com.mine.mio.core.kernel.FakeMessages
import com.mine.mio.core.kernel.FakeModels
import com.mine.mio.core.kernel.FakeSessions
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PluginDaemonAuditTest {
    @Test
    fun `fast plugin run retains origin before terminal event is consumed`() = runTest {
        val eagerScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val sessions = FakeSessions().apply { rows["s"] = ChatSession("s", "test", "a") }
        val messages = FakeMessages()
        val adapter = Adapter()
        val kernel = AgentKernel(eagerScope).apply {
            executor = TurnExecutor { _, listener ->
                messages.rows += ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text("done")))
                listener.onResult("reply")
            }
        }
        val runtime = AgentRuntime(kernel)
        val daemon = PluginDaemonRunner(adapter, runtime, messages, eagerScope)
        val api = PluginHostApiImpl(sessions, FakeAssistants(), messages, FakeModels(), runtime,
            onRunSubmitted = daemon::registerPluginRun)

        api.sendAgentMessage("bot", "s", PluginAgentSendInput("hello"))
        testScheduler.runCurrent()

        assertEquals(1, adapter.received.size, "An admitted plugin run must deliver its own completion even when it finishes immediately")
        assertTrue(adapter.received.single().initiatedBySelf)
    }

    @Test
    fun `poll and event preserve both updates to shared plugin state`() = runTest {
        val pollRead = CompletableDeferred<Unit>()
        val releasePoll = CompletableDeferred<Unit>()
        var state = mapOf("seq" to 1, "heartbeat" to 0)
        val adapter = object : Adapter(hasPoll = true) {
            override suspend fun poll(pluginId: String) {
                val snapshot = state
                pollRead.complete(Unit)
                releasePoll.await()
                state = snapshot + ("heartbeat" to 1)
            }
            override suspend fun dispatchEvent(pluginId: String, event: PluginRuntimeEvent) {
                state = state + ("seq" to 2)
            }
        }
        val kernel = AgentKernel(backgroundScope).apply { executor = TurnExecutor { _, _ -> Unit } }
        PluginDaemonRunner(adapter, AgentRuntime(kernel), FakeMessages(), backgroundScope)
        testScheduler.runCurrent()
        assertTrue(pollRead.isCompleted)
        adapter.events.emit(PluginDirectedEvent("bot", PluginRuntimeEvent(PluginRuntimeEventTypes.WS_MESSAGE, text = "seq=2")))
        testScheduler.runCurrent()
        releasePoll.complete(Unit)
        testScheduler.runCurrent()

        assertEquals(mapOf("seq" to 2, "heartbeat" to 1), state,
            "The QQ heartbeat poll must not overwrite a sequence update from onEvent")
    }

    private open class Adapter(hasPoll: Boolean = false) : PluginRuntimeAdapter {
        val received = mutableListOf<PluginRuntimeEvent>()
        val events = MutableSharedFlow<PluginDirectedEvent>(extraBufferCapacity = 8)
        override val directedEvents = events
        override val descriptors = MutableStateFlow(listOf(PluginRuntimeDescriptor(
            pluginId = "bot", pluginName = "bot", enabled = true,
            hasOnStart = false, hasOnPoll = hasPoll, hasOnEvent = true, pollIntervalMs = 1_000,
            subscribedEvents = PluginRuntimeEventTypes.ALL,
            permissions = setOf("runtime", "agent.send", "ws"),
            missingRequiredSettings = emptyList(), configRevision = 0,
        )))
        override suspend fun start(pluginId: String) = Unit
        override suspend fun poll(pluginId: String) = Unit
        override suspend fun dispatchEvent(pluginId: String, event: PluginRuntimeEvent) { received += event }
    }
}
