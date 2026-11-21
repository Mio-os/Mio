package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.automation.trigger.TimeTriggerEngine
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.TavernPreset
import java.lang.reflect.Proxy
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutomationDispatchTest {
    @Test
    fun `定时唤醒只投递到原会话`() = runBlocking {
        val due = System.currentTimeMillis() - 1_000
        val task = AutomationTask("task", "日报", anchorType = "SESSION", anchorId = "s",
            execution = ExecutionKind.SESSION_WAKE, triggers = listOf(AutomationTrigger.At(due)),
            nextFireAt = due, presetId = "task-preset")
        val fixture = Fixture(task)
        fixture.sessions["s"] = ChatSession("s", "原会话", "assistant") to AgentConfigResolver.builtin
        withTimeout(5_000) {
            fixture.timer.tick()
            val delivery = fixture.deliveries.receive()
            assertEquals("s", delivery.sessionId)
            assertEquals(false, delivery.useFrozenConfig)
            assertEquals(AutomationRunStatus.COMPLETED, fixture.runs.receive().status)
            assertEquals(setOf("s"), fixture.sessions.keys)
        }
    }

    @Test
    fun `范围缺默认预设时记录跳过并且不新建会话`() = runBlocking {
        val task = AutomationTask("task", "日报", anchorType = "SESSION", anchorId = "s",
            execution = ExecutionKind.SESSION_WAKE, triggers = listOf(AutomationTrigger.After(60)))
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
            override suspend fun mainSessionIds() = sessions.keys.toList().ifEmpty { listOf("root") }
            override suspend fun getById(id: String) = sessions[id]?.first
            override suspend fun createWithBaseline(session: ChatSession, baseline: AgentConfigBaseline, origin: AgentConfigSource) {
                sessions[session.id] = session to baseline
            }
        }
        private val taskRepo = object : AutomationRepository by unused() {
            override val tasks = flowOf(definitions.toList())
            override suspend fun getById(id: String) = definitions.firstOrNull { it.id == id }
            override fun observeExecutionError(sessionId: String): kotlinx.coroutines.flow.Flow<String?> = kotlinx.coroutines.flow.flowOf(null)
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
            }, unused(), unused(),
            deliveryLedger = object : com.mine.minechat.core.domain.automation.AutomationDeliveryLedger {
                override suspend fun begin(task: AutomationTask,
                    claim: com.mine.minechat.core.domain.automation.AutomationDeliveryClaim?,
                    run: AutomationRun,
                ): Long {
                    if (run.status == AutomationRunStatus.SKIPPED) recordedRuns.send(run)
                    return 1L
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
