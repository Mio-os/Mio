package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.kernel.FakeAssistants
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.kernel.RunState
import com.mine.mio.core.model.*
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PluginOutputDeliveryTest {
    @Test
    fun `body is delivered before tool finishes then image and next body arrive separately`() = runTest {
        val releaseTool = CompletableDeferred<Unit>()
        val toolEntered = CompletableDeferred<Unit>()
        val tool = object : Tool {
            override val definition = ToolDefinition("generate_image", "fixture", JsonObject(emptyMap()), ToolSource.LOCAL, "fixture")
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = error("dispatcher owns fixture")
        }
        val f = Fixture(backgroundScope, listOf(
            listOf(ChatStreamEvent.ThinkingDelta("private thought"), ChatStreamEvent.TextDelta("first body"),
                ChatStreamEvent.ToolCalls(listOf(ToolCall("c", "generate_image", JsonObject(emptyMap())))), ChatStreamEvent.Done()),
            listOf(ChatStreamEvent.ThinkingDelta("another thought"), ChatStreamEvent.TextDelta("second body"), ChatStreamEvent.Done()),
        ), tools = listOf(tool)) { _, _ ->
            toolEntered.complete(Unit)
            releaseTool.await()
            ToolResultContent("generated", images = listOf("image://generated"))
        }
        f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(config = SessionConfig(chatModelId = "m", localTools = listOf("fixture")))
        val adapter = Receiver()
        val daemon = PluginDaemonRunner(adapter, f.runtime, f.messages, backgroundScope)
        runCurrent()
        val submitted = api(f, daemon).sendAgentMessage("owner", "s", PluginAgentSendInput("draw"))
        runCurrent()
        assertTrue(toolEntered.isCompleted)
        assertEquals(RunState.RUNNING, f.runtime.kernel.getRun(RunId(submitted.runId))?.state)
        assertEquals("first body", adapter.owned().single().text, "QQ must receive the completed batch while the tool is still running")
        releaseTool.complete(Unit)
        runCurrent()
        val events = adapter.owned()
        assertEquals(listOf("first body", "", "second body"), events.map { it.text })
        assertEquals(listOf(RunOutputArtifact("image", "image://generated", "generate_image")), events[1].artifacts)
        assertEquals(3, events.map { it.outputId }.distinct().size)
        assertTrue(events.all { it.originRunId == submitted.runId && it.initiatedBySelf })
        assertTrue(adapter.received["other"].orEmpty().isEmpty())
        assertEquals(3, adapter.received.getValue("reader").size)
        assertTrue(adapter.received.getValue("reader").none { it.initiatedBySelf })
    }

    @Test
    fun `plain user runs are visible only to messages read subscribers`() = runTest {
        val f = Fixture(backgroundScope, answers("user reply"))
        val adapter = Receiver()
        PluginDaemonRunner(adapter, f.runtime, f.messages, backgroundScope)
        runCurrent()
        f.commands.submitExternal("s", listOf(ChatMessagePart.Text("user")))
        runCurrent()
        assertTrue(adapter.owned().isEmpty())
        assertEquals("user reply", adapter.received.getValue("reader").single().text)
    }

    @Test
    fun `direct interventions in FREE and FLOW emit one committed body without model calls`() = runTest {
        for (mode in RunMode.entries) {
            val f = Fixture(backgroundScope, answers())
            f.registry.registerTurnHook(object : com.mine.mio.core.domain.lifecycle.TurnLifecycleHook {
                override val id = "test.short_circuit"
                override val priority = 10
                override suspend fun beforeTurn(context: com.mine.mio.core.domain.lifecycle.TurnBeforeContext) =
                    com.mine.mio.core.domain.lifecycle.TurnBeforeResult.ShortCircuit(context.turn.input)
            })
            f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(config = SessionConfig(
                chatModelId = "m", runMode = mode, flowId = "g",
            ))
            val adapter = Receiver()
            val daemon = PluginDaemonRunner(adapter, f.runtime, f.messages, backgroundScope)
            runCurrent()
            f.runtime.awaitReady().submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("direct body")),
                source = RunSource.USER, context = RunContext.user("s").copy(outputOrigin = RunOutputOrigin("owner", "direct"))))
            runCurrent()
            assertEquals(listOf("direct body"), adapter.owned().map { it.text }, mode.name)
            assertEquals(0, f.stream.calls)
        }
    }

    @Test
    fun `FLOW visible main output is forwarded once`() = runTest {
        val f = Fixture(backgroundScope, answers("flow body"))
        f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(config = SessionConfig(chatModelId = "m", runMode = RunMode.FLOW, flowId = "g"))
        val adapter = Receiver()
        val daemon = PluginDaemonRunner(adapter, f.runtime, f.messages, backgroundScope)
        runCurrent()
        api(f, daemon).sendAgentMessage("owner", "s", PluginAgentSendInput("flow"))
        runCurrent()
        assertEquals(listOf("flow body"), adapter.owned().map { it.text })
    }

    @Test
    fun `background outputs keep original origin after terminal and also deliver with notify disabled`() = runTest {
        val f = Fixture(backgroundScope, answers("submitted", "later request", "background acknowledged"))
        val adapter = Receiver()
        val daemon = PluginDaemonRunner(adapter, f.runtime, f.messages, backgroundScope)
        val sink = RuntimeBackgroundDelivery(f.runtime, f.sessions, backgroundScope,
            listOf(BackgroundEventObserver(daemon::notifyBackgroundResult)))
        runCurrent()
        val host = api(f, daemon)
        val original = host.sendAgentMessage("owner", "s", PluginAgentSendInput("generate"))
        runCurrent()
        host.sendAgentMessage("other", "s", PluginAgentSendInput("later"))
        runCurrent()
        val context = RunContext(outputOrigin = RunOutputOrigin("owner", original.runId)).continuation()
        val media = listOf("generate_image" to "image", "generate_image_advanced" to "image", "generate_video" to "video")
        for ((tool, kind) in media) sink.submit(AgentEvent(
            jobId = tool, sessionId = "s", kind = AgentEvent.Kind.FINISHED, text = "done",
            context = context, notify = false, artifacts = listOf(JobArtifact(kind, "$kind://$tool")), sourceTool = tool,
        ))
        runCurrent()
        val attachments = adapter.owned().filter { it.artifacts.isNotEmpty() }
        assertEquals(3, attachments.size)
        assertTrue(attachments.all { it.originRunId == original.runId })
        assertEquals(media.map { it.first }, attachments.map { it.artifacts.single().sourceTool })
        assertEquals(2, f.stream.calls, "notify=false sends media without invoking another model")
        assertEquals(1, adapter.received.getValue("other").size)
        sink.submit(AgentEvent("resume", "s", AgentEvent.Kind.FINISHED, "ready", context = context))
        testScheduler.advanceTimeBy(2_000)
        runCurrent()
        assertEquals("background acknowledged", adapter.owned().last().text)
        assertEquals(original.runId, adapter.owned().last().originRunId)
    }

    @Test
    fun `failed or unowned background output never guesses a plugin target`() = runTest {
        val f = Fixture(backgroundScope, answers())
        val adapter = Receiver()
        val daemon = PluginDaemonRunner(adapter, f.runtime, f.messages, backgroundScope)
        runCurrent()
        val event = AgentEvent("job", "s", AgentEvent.Kind.FINISHED, "done", notify = false,
            artifacts = listOf(JobArtifact("video", "video://one")), sourceTool = "generate_video")
        daemon.notifyBackgroundResult(event)
        daemon.notifyBackgroundResult(event.copy(kind = AgentEvent.Kind.FAILED,
            context = RunContext(outputOrigin = RunOutputOrigin("owner", "run")) ))
        runCurrent()
        assertTrue(adapter.received.isEmpty())
    }

    @Test
    fun `first background artifact after lazy daemon construction is delivered`() = runTest {
        val f = Fixture(backgroundScope, answers())
        val adapter = Receiver()
        val daemon = PluginDaemonRunner(adapter, f.runtime, f.messages, backgroundScope)
        daemon.notifyBackgroundResult(AgentEvent("instant", "s", AgentEvent.Kind.FINISHED, "done",
            context = RunContext(outputOrigin = RunOutputOrigin("owner", "original")), notify = false,
            artifacts = listOf(JobArtifact("image", "mio-image://v1/first")), sourceTool = "generate_image"))
        runCurrent()
        assertEquals("mio-image://v1/first", adapter.owned().single().artifacts.single().reference)
    }

    @Test
    fun `startup hook can submit an instant run without losing its first output`() = runTest {
        val f = Fixture(backgroundScope, answers("startup body"))
        val receiver = Receiver()
        val adapter = object : PluginRuntimeAdapter by receiver {
            override val descriptors = MutableStateFlow(receiver.descriptors.value.map { it.copy(hasOnStart = it.pluginId == "owner") })
            override suspend fun start(pluginId: String) {
                f.runtime.awaitReady().submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("startup")),
                    context = RunContext(outputOrigin = RunOutputOrigin("owner", "startup"))))
            }
        }
        PluginDaemonRunner(adapter, f.runtime, f.messages, backgroundScope)
        runCurrent()
        assertEquals("startup body", receiver.owned().single().text)
    }

    private fun api(f: Fixture, daemon: PluginDaemonRunner) = PluginHostApiImpl(
        f.sessions, FakeAssistants(), f.messages, f.models, f.runtime,
        onRunSubmitted = daemon::registerPluginRun, onRunSubmitFailed = daemon::unregisterPluginRun,
    )

    private class Receiver : PluginRuntimeAdapter {
        val received = mutableMapOf<String, MutableList<PluginRuntimeEvent>>()
        fun owned() = received["owner"].orEmpty()
        override val descriptors = MutableStateFlow(listOf("owner", "other", "reader").map { id ->
            PluginRuntimeDescriptor(
                pluginId = id, pluginName = id, enabled = true, hasOnStart = false, hasOnPoll = false,
                hasOnEvent = true, pollIntervalMs = 1_000, subscribedEvents = setOf(PluginRuntimeEventTypes.OUTPUT_READY),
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
