package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.automation.trigger.TimeTriggerEngine
import com.mine.minechat.core.domain.automation.AutomationRoundsCounter
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.model.AgentConfigOverrides
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.TavernPreset
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutomationDispatchTest {
    @Test
    fun `定时交叉会话为没有旧会话的指定助手新建主会话`() = runBlocking {
        val assistant = "new-assistant"
        val fireAt = System.currentTimeMillis() - 1_000
        val task = AutomationTask("task", "日报", anchorType = "ASSISTANT", anchorId = assistant,
            execution = ExecutionKind.DELIVER, triggers = listOf(AutomationTrigger.At(fireAt)),
            nextFireAt = fireAt, updatedAt = 123)
        val assistantConfig = AgentConfigResolver.builtin.copy(
            values = SessionConfig(chatModelId = "assistant-model", presetId = "assistant-preset"),
        )
        val overrides = AgentConfigResolver.patchField(
            AgentConfigOverrides(), "presetId", SessionConfig(presetId = "task-preset"),
        )
        val resolved = AgentConfigResolver.automation(assistantConfig, task.id, overrides)
        val fixture = Fixture(task.copy(presetId = resolved.values.presetId, resolvedConfig = resolved))
        assertTrue(fixture.sessions.isEmpty())

        withTimeout(5_000) {
            val delivery = async(start = CoroutineStart.UNDISPATCHED) { fixture.deliveries.receive() }
            fixture.timer.tick()
            val request = delivery.await()
            val run = fixture.runs.receive()
            val (session, baseline) = fixture.sessions.getValue(request.sessionId)
            assertEquals(1, fixture.sessions.size)
            assertEquals(assistant, session.assistantId)
            assertEquals(SessionType.MAIN, session.sessionType)
            assertNull(session.parentSessionId)
            assertEquals("assistant-model", baseline.values.chatModelId)
            assertEquals("task-preset", baseline.values.presetId)
            assertTrue(request.useFrozenConfig)
            assertEquals(AutomationRunStatus.COMPLETED, run.status)
            assertEquals(session.id, run.sessionId)
        }
    }

    @Test
    fun `同配置的内置和公共任务调用同一个沉淀动作`() = runBlocking {
        val task = AutomationTask("public", "记忆沉淀", anchorType = "GLOBAL", anchorId = "",
            presetId = "task-preset", action = AutomationAction.MEMORY_CONSOLIDATE)
        val builtin = task.copy(id = "builtin", kind = AutomationKind.SYSTEM)
        val fixture = Fixture(task, builtin)
        val calls = Channel<AutomationTask>(2)
        fixture.dispatcher.registerRunner(object : AutomationOrchestrator.TaskRunner {
            override val action = AutomationAction.MEMORY_CONSOLIDATE
            override suspend fun execute(task: AutomationTask, source: TriggerSource, payload: String?): AutomationRun {
                assertEquals(TriggerSource.MANUAL, source)
                assertEquals("root", payload)
                calls.send(task)
                return AutomationRun(taskId = task.id, startedAt = 1, status = AutomationRunStatus.COMPLETED)
            }
        })
        withTimeout(5_000) {
            for (candidate in listOf(task, builtin)) {
                fixture.dispatcher.runNow(candidate.id)
                assertEquals(candidate, calls.receive())
                assertEquals(candidate.id, fixture.runs.receive().taskId)
            }
        }
    }

    @Test
    fun `单会话重试使用最新任务范围`() = runBlocking {
        val task = AutomationTask("memory", "整理记忆", anchorType = "SESSION", anchorId = "a",
            presetId = "task-preset", action = AutomationAction.MEMORY_CONSOLIDATE)
        val fixture = Fixture(task)
        for (id in listOf("a", "b")) {
            fixture.sessions[id] = ChatSession(id = id, title = id, assistantId = "assistant") to com.mine.minechat.core.domain.session.AgentConfigResolver.builtin
        }
        val visited = mutableListOf<String?>()
        fixture.dispatcher.registerRunner(object : AutomationOrchestrator.TaskRunner {
            override val action = AutomationAction.MEMORY_CONSOLIDATE
            override suspend fun execute(task: AutomationTask, source: TriggerSource, payload: String?): AutomationRun {
                visited += payload
                return AutomationRun(taskId = task.id, startedAt = 1, status = AutomationRunStatus.COMPLETED)
            }
        })
        fixture.dispatcher.runMemory(task.id, "b")
        fixture.dispatcher.runMemory(task.id, "a")
        assertEquals(listOf("a"), visited)
        assertEquals("a", fixture.runs.receive().sessionId)
    }

    @Test
    fun `范围缺默认预设时记录跳过并且不新建会话`() = runBlocking {
        val task = AutomationTask("task", "日报", anchorType = "ASSISTANT", anchorId = "assistant",
            execution = ExecutionKind.DELIVER, triggers = listOf(AutomationTrigger.After(60)))
        val fixture = Fixture(task)
        fixture.dispatcher.runScheduled(task)
        val run = withTimeout(5_000) { fixture.runs.receive() }
        assertEquals(AutomationRunStatus.SKIPPED, run.status)
        assertTrue(run.error.orEmpty().contains("范围缺少有效预设"))
        assertTrue(fixture.sessions.isEmpty())
    }

    private class Fixture(vararg definitions: AutomationTask) {
        val sessions = mutableMapOf<String, Pair<ChatSession, AgentConfigBaseline>>()
        val runs = Channel<AutomationRun>(4)
        val bus = AutomationDeliverBus()
        val deliveries = Channel<com.mine.minechat.core.domain.automation.AutomationDelivery>(4)

        private val sessionRepo = object : SessionRepository by unused() {
            override suspend fun mainSessionIds() = listOf("root")
            override suspend fun getById(id: String) = sessions[id]?.first
            override suspend fun createWithBaseline(session: ChatSession, baseline: AgentConfigBaseline, origin: AgentConfigSource) {
                sessions[session.id] = session to baseline
            }
        }
        private val taskRepo = object : AutomationRepository by unused() {
            override val tasks = flowOf(definitions.toList())
            override suspend fun getById(id: String) = definitions.firstOrNull { it.id == id }
            override suspend fun recordRun(run: AutomationRun) { runs.send(run) }
            override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean {
                assertNull(nextFireAt)
                assertTrue(firedAt != null)
                return true
            }
        }
        val recordedRuns = runs
        val dispatcher = AutomationOrchestrator(
            taskRepo, AutomationChildEngine(sessionRepo, unused(), lazy { error("unexpected child run") }),
            AutomationEventBus(), bus, sessionRepo, unused { method, args ->
                check(method == "getById")
                com.mine.minechat.core.model.Assistant(id = args[0] as String, name = "assistant", avatar = "", modelId = "m1")
            }, unused<AutomationRoundsCounter>(), unused(),
            deliveryLedger = object : com.mine.minechat.core.domain.automation.AutomationDeliveryLedger {
                override suspend fun begin(task: AutomationTask,
                    claim: com.mine.minechat.core.domain.automation.AutomationDeliveryClaim?,
                    runs: List<AutomationRun>,
                ): List<Long> {
                    runs.filter { it.status == AutomationRunStatus.SKIPPED }.forEach { recordedRuns.send(it) }
                    return runs.mapIndexed { index, _ -> index.toLong() + 1 }
                }
                override suspend fun setTarget(id: Long, sessionId: String) = Unit
                override suspend fun finish(run: AutomationRun) { runs.send(run) }
                override suspend fun unfinished() = emptyList<AutomationRun>()
            },
            turns = lazy { object : com.mine.minechat.core.domain.automation.AutomationTurnPort {
                override suspend fun submit(delivery: com.mine.minechat.core.domain.automation.AutomationDelivery):
                    com.mine.minechat.core.domain.automation.AutomationDeliveryResult {
                    deliveries.send(delivery)
                    return com.mine.minechat.core.domain.automation.AutomationDeliveryResult(AutomationRunStatus.COMPLETED)
                }
                override fun recoveredResult(runId: String): com.mine.minechat.core.domain.automation.AutomationDeliveryResult? = null
            } },
            presets = unused { method, args ->
                check(method == "getById")
                TavernPreset(id = "task-preset", name = "任务预设").takeIf { it.id == args[0] }
            },
        )
        val timer = TimeTriggerEngine(taskRepo, dispatcher::runScheduled, dispatcher::runScheduledDelivery)
    }

    private companion object {
        inline fun <reified T> unused(noinline call: (String, Array<Any?>) -> Any? = { method, _ -> error(method) }): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
                call(method.name, args ?: emptyArray())
            } as T
    }
}
