package com.mine.minechat.core.automation.trigger

import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// TimeTriggerEngine 系统唤醒时间计算与 tickNow 回调回归。
class TimeTriggerWakeupTest {

    private fun fakeRepo(initial: List<AutomationTask>): Pair<MutableStateFlow<List<AutomationTask>>, AutomationRepository> {
        val state = MutableStateFlow(initial)
        val proxy = Proxy.newProxyInstance(
            AutomationRepository::class.java.classLoader,
            arrayOf(AutomationRepository::class.java),
        ) { _, method, _ -> error("unexpected call: ${method.name}") } as AutomationRepository
        val repo = object : AutomationRepository by proxy {
            override val tasks = state
            override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean {
                state.value = state.value.map {
                    if (it.id == task.id) it.copy(nextFireAt = nextFireAt) else it
                }
                return true
            }
        }
        return state to repo
    }

    @Test
    fun `tickNow 上报最早下一次触发时刻且全部停用时清零`() = runBlocking {
        val futureA = System.currentTimeMillis() + 120_000L
        val futureB = System.currentTimeMillis() + 60_000L
        val taskA = AutomationTask(
            id = "a",
            title = "A",
            anchorType = "SESSION",
            anchorId = "s",
            execution = ExecutionKind.SESSION_WAKE,
            enabled = true,
            triggers = listOf(AutomationTrigger.At(futureA)),
            nextFireAt = futureA,
        )
        val taskB = taskA.copy(
            id = "b",
            title = "B",
            triggers = listOf(AutomationTrigger.At(futureB)),
            nextFireAt = futureB,
        )
        val (state, repo) = fakeRepo(listOf(taskA, taskB))
        val reported = mutableListOf<Long?>()
        val engine = TimeTriggerEngine(repo, onFire = {})
        engine.setWakeupListener { reported += it }

        val next = engine.tickNow()
        assertEquals(futureB, next)
        assertEquals(futureB, reported.last())

        state.value = listOf(taskA.copy(enabled = false), taskB.copy(enabled = false))
        val cleared = engine.tickNow()
        assertNull(cleared)
        assertNull(reported.last())
        assertTrue(reported.size >= 2)
    }

    @Test
    fun `未填 nextFireAt 的启用定时任务在 computeEarliestNextFire 仍能算出唤醒时刻`() {
        val now = System.currentTimeMillis()
        val task = AutomationTask(
            id = "c",
            title = "C",
            anchorType = "SESSION",
            anchorId = "s",
            execution = ExecutionKind.SESSION_WAKE,
            enabled = true,
            triggers = listOf(AutomationTrigger.After(300)),
            createdAt = now - 60_000L,
            nextFireAt = null,
        )
        val (_, repo) = fakeRepo(listOf(task))
        val engine = TimeTriggerEngine(repo, onFire = {})
        val next = engine.computeEarliestNextFire(listOf(task), now)
        assertNotNull(next)
        assertTrue(next!! > now)
    }
}
