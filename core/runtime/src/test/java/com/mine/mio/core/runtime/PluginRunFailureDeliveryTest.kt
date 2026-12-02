package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginRuntimeAdapter
import com.mine.mio.core.domain.tool.PluginRuntimeDescriptor
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginRuntimeEventTypes
import com.mine.mio.core.kernel.FakeAssistants
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.kernel.RunState
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PluginRunFailureDeliveryTest {
    @Test
    fun `queued early failure belongs to its owner after another plugins run completes`() = runTest {
        val fixture = Fixture(backgroundScope, answers("first completed"))
        val kernel = fixture.runtime.kernel
        val executeProduction = checkNotNull(kernel.executor)
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        var executed = 0
        kernel.executor = TurnExecutor { request, listener ->
            val ordinal = ++executed
            if (ordinal == 1) {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
            executeProduction.execute(request, listener)
            // 下一项由真实 SendTurnPipeline 在进入 AgentLoop 前报告模型缺失。
            if (ordinal == 1) fixture.models.rows.clear()
        }
        val adapter = FailureSubscribers()
        val api = api(fixture, PluginDaemonRunner(adapter, fixture.runtime, fixture.messages, backgroundScope))
        runCurrent()
        val first = api.sendAgentMessage("other", "s", PluginAgentSendInput("first"))
        runCurrent()
        assertTrue(firstEntered.isCompleted)
        val queued = api.sendAgentMessage("owner", "s", PluginAgentSendInput("second"))
        runCurrent()
        assertEquals(RunState.QUEUED, kernel.getRun(RunId(queued.runId))?.state)
        releaseFirst.complete(Unit)
        runCurrent()

        assertEquals(RunState.COMPLETED, kernel.getRun(RunId(first.runId))?.state)
        assertEquals(RunState.FAILED, kernel.getRun(RunId(queued.runId))?.state)
        assertDelivery(adapter, queued.runId)
    }

    @Test
    fun `immediate early failure reaches owner once without messages read permission`() = runTest {
        val fixture = Fixture(backgroundScope, emptyList())
        fixture.models.rows.clear()
        val adapter = FailureSubscribers()
        val api = api(fixture, PluginDaemonRunner(adapter, fixture.runtime, fixture.messages, backgroundScope))
        runCurrent()
        val sent = api.sendAgentMessage("owner", "s", PluginAgentSendInput("request"))
        runCurrent()

        assertEquals(RunState.FAILED, fixture.runtime.kernel.getRun(RunId(sent.runId))?.state)
        assertDelivery(adapter, sent.runId)
    }

    private fun api(fixture: Fixture, daemon: PluginDaemonRunner) = PluginHostApiImpl(
        fixture.sessions, fixture.assistants, fixture.messages, fixture.models, fixture.runtime,
        onRunSubmitted = daemon::registerPluginRun,
        onRunSubmitFailed = daemon::unregisterPluginRun,
    )

    private fun assertDelivery(adapter: FailureSubscribers, runId: String) {
        val owned = adapter.received.getValue("owner").single()
        assertEquals(runId, owned.runId)
        assertEquals("会话绑定的模型已被删除，请重新选择模型", owned.error)
        assertTrue(owned.initiatedBySelf)
        assertTrue(adapter.received["other"].orEmpty().isEmpty())
        val observed = adapter.received.getValue("reader").single()
        assertEquals(runId, observed.runId)
        assertFalse(observed.initiatedBySelf)
    }

    private class FailureSubscribers : PluginRuntimeAdapter {
        val received = mutableMapOf<String, MutableList<PluginRuntimeEvent>>()
        override val descriptors = MutableStateFlow(listOf("owner", "other", "reader").map { id ->
            PluginRuntimeDescriptor(
                pluginId = id, pluginName = id, enabled = true,
                hasOnStart = false, hasOnPoll = false, hasOnEvent = true, pollIntervalMs = 1_000,
                subscribedEvents = setOf(PluginRuntimeEventTypes.TURN_FAILED),
                permissions = setOf("runtime", "agent.send") + if (id == "reader") setOf("messages.read") else emptySet(),
                missingRequiredSettings = emptyList(), configRevision = 0,
            )
        })
        override suspend fun start(pluginId: String) = Unit
        override suspend fun poll(pluginId: String) = Unit
        override suspend fun dispatchEvent(pluginId: String, event: PluginRuntimeEvent) {
            received.getOrPut(pluginId) { mutableListOf() } += event
        }
    }
}
