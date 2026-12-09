package com.mine.mio.core.runtime

import com.mine.mio.core.agent.orchestrate.ChatGenerationRunner
import com.mine.mio.core.agent.orchestrate.ContextBudgetImpl
import com.mine.mio.core.agent.orchestrate.SessionTaskResolverImpl
import com.mine.mio.core.domain.automation.RoundAutomation
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.session.*
import com.mine.mio.core.domain.task.ContextCompressor
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.kernel.*
import com.mine.mio.core.model.*
import com.mine.mio.core.session.SessionRecorder
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AgentRuntimeFactoryTest {
    private val failures = mutableListOf<String>()

    @org.junit.jupiter.api.BeforeEach
    fun captureFailures() = com.mine.mio.core.model.log.MineLog.install { _, tag, message, error ->
        failures += "$tag $message ${error?.stackTraceToString().orEmpty()}"
    }

    @org.junit.jupiter.api.AfterEach
    fun resetLog() = com.mine.mio.core.model.log.MineLog.reset()

    @Test
    fun `cold start serves two entry points and persists replies without a presentation consumer`() = runTest {
        val f = Fixture(backgroundScope, answers("external reply", "human reply"))
        val first = async { f.runtime.awaitReady() }
        val second = async { f.runtime.awaitReady() }
        assertSame(first.await(), second.await())
        assertEquals(1, f.loads)

        val external = f.commands.submitExternal("s", parts("external input"))
        val user = f.send.send(SendChat("s", NewChat("a", "m"), parts("human input"), "user-request", null))
            as SendChatResult.Accepted
        val externalRun = f.queries.awaitRun(external)!!
        val userRun = f.queries.awaitRun(user.runId)!!
        assertEquals(AgentRunView.State.COMPLETED, externalRun.state, failures::toString)
        assertEquals(AgentRunView.State.COMPLETED, userRun.state)
        val timeline = f.queries.timeline("s").associateBy { it.id }
        assertEquals(parts("external reply"), timeline.getValue(externalRun.resultMessageId!!).parts)
        assertEquals(parts("human reply"), timeline.getValue(userRun.resultMessageId!!).parts)
        assertEquals(listOf("external", "user"), f.messages.userSources.values.toList())
        assertEquals(listOf("s"), f.completedSessions, "只有人工发起的主回复参与轮次自动化")
        assertEquals(2, f.stream.calls)
    }

    @Test
    fun `manual direct completion persists one reply without model calls`() = runTest {
        val f = Fixture(backgroundScope, answers())
        f.registry.registerTurnHook(object : com.mine.mio.core.domain.lifecycle.TurnLifecycleHook {
            override val id = "test.short_circuit"
            override val priority = 10
            override suspend fun beforeTurn(context: com.mine.mio.core.domain.lifecycle.TurnBeforeContext) =
                com.mine.mio.core.domain.lifecycle.TurnBeforeResult.ShortCircuit(context.turn.input)
        })
        f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(
            config = SessionConfig(chatModelId = "m"),
        )
        val send = f.send.send(SendChat("s", NewChat("a", "m"), parts("direct"), "request", null)) as SendChatResult.Accepted
        val run = f.queries.awaitRun(send.runId)!!
        assertEquals(AgentRunView.State.COMPLETED, run.state, failures::toString)
        val savedParts = f.queries.timeline("s").single { it.id == run.resultMessageId }.parts
        assertEquals(parts("direct"), savedParts.filterNot { it is ChatMessagePart.Hook })
        val hookLog = savedParts.filterIsInstance<ChatMessagePart.Hook>().single()
        assertEquals("test.short_circuit", hookLog.hookId)
        assertEquals("blocked", hookLog.status)
        assertEquals(0, f.stream.calls)
        assertEquals(listOf("s"), f.completedSessions)
    }

    @Test
    fun `missing model network and message persistence failures retain typed outcomes`() = runTest {
        val f = Fixture(backgroundScope, listOf(listOf(ChatStreamEvent.Failed("provider rejected", 400))))
        val network = f.commands.submitExternal("s", parts("network"))
        assertEquals(AgentRunView.State.FAILED, f.queries.awaitRun(network)?.state)
        f.models.rows.clear()
        val missing = f.commands.submitExternal("s", parts("missing model"))
        assertEquals(AgentRunView.State.FAILED, f.queries.awaitRun(missing)?.state)
        f.messages.failUserAppendAtSize = f.messages.rows.size
        val storage = f.commands.submitExternal("s", parts("storage failure"))
        val run = f.queries.awaitRun(storage)!!
        assertEquals(AgentRunView.State.FAILED, run.state)
        assertNull(run.resultMessageId)
        assertEquals(1, f.stream.calls, failures::toString)
        assertTrue(f.completedSessions.isEmpty())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `background results aggregate off screen and stale workspace results do not execute`() = runTest {
        val f = Fixture(backgroundScope, answers("result acknowledged"))
        f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(
            config = SessionConfig(chatModelId = "m", workspaceBindingId = "current"),
        )
        val sink = RuntimeBackgroundDelivery(f.runtime, f.sessions, backgroundScope)
        sink.submit(AgentEvent("old", "s", AgentEvent.Kind.FINISHED, "ignore", workspaceBindingId = "previous"))
        sink.submit(AgentEvent("one", "s", AgentEvent.Kind.FINISHED, "work one", workspaceBindingId = "current"))
        sink.submit(AgentEvent("two", "s", AgentEvent.Kind.FAILED, "work two", workspaceBindingId = "current"))
        testScheduler.runCurrent()
        testScheduler.advanceTimeBy(2_000)
        testScheduler.runCurrent()
        val run = f.runtime.awaitReady().runs().single()
        assertEquals(RunSource.JOB, run.source)
        assertEquals(RunState.COMPLETED, run.state, failures::toString)
        assertEquals(parts("work one\n\nwork two"), f.messages.rows.first().parts)
    }

    @Test
    fun `automation uses supplied correlation and only completes after the reply is committed`() = runTest {
        val f = Fixture(backgroundScope, answers("report"))
        val task = AutomationTask("task", "Report", anchorType = "SESSION", anchorId = "s", execution = ExecutionKind.SESSION_WAKE,
            presetId = BUILTIN_PRESET_ID, triggers = listOf(AutomationTrigger.After(60)),
            resolvedConfig = AgentConfigResolver.builtin.copy(values = SessionConfig(chatModelId = "m", presetId = BUILTIN_PRESET_ID)))
        f.task = task
        val turns = RuntimeAutomationTurns(f.runtime)
        f.runtime.awaitReady()
        val request = com.mine.mio.core.domain.automation.AutomationDelivery("delivery", task.id, "s", "run report", false)
        assertEquals(AutomationRunStatus.COMPLETED, turns.submit(request).status, failures::toString)
        assertEquals(parts("report"), f.messages.rows.single { it.id == f.queries.run("delivery")?.resultMessageId }.parts)
        assertEquals(AutomationRunStatus.COMPLETED, turns.recoveredResult("delivery")?.status)
        f.task = task.copy(enabled = false)
        assertEquals(AutomationRunStatus.SKIPPED, turns.submit(request.copy(runId = "disabled")).status)
        assertEquals("AUTOMATION_UNAVAILABLE", f.queries.run("disabled")?.failureCode)
        assertEquals(1, f.stream.calls)
    }

    @Test
    fun `trusted client answers only its root and disposal releases the host`() = runTest {
        val sessions = FakeSessions().apply {
            rows["s"] = ChatSession("s", "Root", "a")
            rows["child"] = ChatSession("child", "Child", "a", parentSessionId = "s", sessionType = SessionType.SUBAGENT)
        }
        var bound: String? = null
        val questions = QuestionBusImpl { bound == it }
        val permissions = object : SessionPermissions by port<SessionPermissions>() {
            override fun attachApprovalHost(sessionId: String): AutoCloseable {
                bound = sessionId
                return AutoCloseable { bound = null; questions.cancelOwner(sessionId) }
            }
            override fun pending(sessionId: String) = flowOf(emptyList<ToolApprovalRequest>())
        }
        val runtime = RuntimeInteractions(sessions, questions, permissions)
        assertNull(runtime.attach("missing"))
        val client = checkNotNull(runtime.attach("child"))
        assertEquals("s", client.rootSessionId)
        val pending = PendingQuestion("q", "Continue?", emptyList(), false, 0, sessionId = "child", rootSessionId = "s")
        val answer = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { questions.ask(pending) }
        questions.answer("wrong-root", "q", "wrong")
        assertFalse(answer.isCompleted)
        client.answer("q", "accepted")
        assertEquals("accepted", answer.await())
        client.close()
        assertNull(bound)
        assertThrows(IllegalStateException::class.java) { client.answer("q", "stale") }
    }

    internal class Fixture(
        scope: CoroutineScope,
        scripts: List<List<ChatStreamEvent>>,
        sessionPreset: TavernPreset? = null,
        store: KernelStore = KernelStore.Noop,
        tools: List<Tool> = emptyList(),
        val registry: TurnPipelineRegistry = TurnPipelineRegistry(),
        dispatchTool: suspend (String, TurnIdentity) -> ToolResultContent = { name, _ -> error("Unexpected tool $name") },
    ) {
        val sessions = FakeSessions().apply { rows["s"] = ChatSession("s", "Test", "a", modelId = "m") }
        val assistants = FakeAssistants().apply { rows["a"] = Assistant("a", "Test", "") }
        val models = FakeModels().apply { rows["m"] = ModelInfo(id = "m", wireId = "test", name = "Test", providerId = "p") }
        private val providers = FakeProviders().apply { rows["p"] = Provider(id = "p", name = "Test", type = ProviderType.OpenAI) }
        val messages = FakeMessages()
        val stream = ScriptedStream(scripts)
        val completedSessions = mutableListOf<String>()
        var loads = 0
        var task: AutomationTask? = null
        private val preset = FakePresets(sessionPreset)
        private val settings = FakeSettings()
        private val budget = ContextBudgetImpl(sessions, models, messages, settings, ContextCompressor(models, providers, stream)::compress)
        private val resolver = SessionTaskResolverImpl(sessions, assistants)
        private val timeline = RuntimeTimeline()
        private val assembler = ChatPromptAssembler(preset, settings, models)
        private val catalog = object : ToolCatalog {
            override fun all() = tools
            override fun findByName(name: String) = tools.find { it.definition.name == name }
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        private val dispatcher = object : ToolDispatcher {
            override suspend fun dispatch(name: String, arguments: kotlinx.serialization.json.JsonObject,
                identity: TurnIdentity, callId: String?): ToolResultContent = dispatchTool(name, identity)
        }
        private val descRepo = FakeDescRepo()
        private val mcpRepo = FakeMcpRepo()
        private val reveals = ToolRevealRegistry()

        val runtime = AgentRuntimeFactory(
            sessions, assistants, messages, models, resolver, budget, SessionRecorder.Noop, port { method, args ->
                check(method == "getById")
                task?.takeIf { it.id == args[0] }
            }, preset,
            object : com.mine.mio.core.domain.automation.AutomationEventPort {
                override fun emit(event: String, payload: String?) { completedSessions += requireNotNull(payload) }
            }, timeline, GreetingSeeder(settings, messages),
            pipelineRegistry = registry,
        ).create(scope, object : KernelStore by store {
            override suspend fun load(): KernelSnapshot {
                loads++
                return store.load()
            }
        }, runner = { inbox ->
            ChatGenerationRunner(
                models, providers, stream, catalog, dispatcher, descRepo, mcpRepo, reveals, assembler,
                ToolLoopCompactor(ContextCompressor(models, providers, stream), settings),
                inboxFor = inbox, pipelineRegistry = registry,
            )
        }, subagent = { error("Unexpected child dispatch") }, deleteSession = { _, id ->
            sessions.delete(id)
            notifySessionDeleted(registry, id)
        })
        val commands = RuntimeAgentCommands(runtime, sessions, messages, assistants, resolver, budget, assembler, timeline)
        val send = RuntimeSessionSend(runtime, sessions, assistants)
        val queries = RuntimeAgentQueries(runtime)
    }

    internal companion object {
        fun parts(text: String) = listOf(ChatMessagePart.Text(text))
        fun answers(vararg texts: String) = texts.map { listOf(ChatStreamEvent.TextDelta(it), ChatStreamEvent.Done()) }
        inline fun <reified T> port(crossinline handle: (String, Array<out Any?>) -> Any? = { name, _ -> error(name) }): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
                handle(method.name, args ?: emptyArray())
            } as T
    }
}
