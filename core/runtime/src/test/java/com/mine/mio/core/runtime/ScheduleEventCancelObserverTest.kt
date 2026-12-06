package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.ExecutionKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 验证 ScheduleEventCancelObserver 仅在后台 FINISHED/FAILED 终态时取消匹配的一次性定时唤醒，忽略 PROGRESS 提醒与跨会话事件。
class ScheduleEventCancelObserverTest {

    private class FakeRepo(initial: List<AutomationTask>) : AutomationRepository {
        val rows = initial.associateBy { it.id }.toMutableMap()
        private val flow = MutableStateFlow(initial)
        override val tasks: Flow<List<AutomationTask>> = flow
        override suspend fun getById(id: String) = rows[id]
        override suspend fun upsert(task: AutomationTask) { rows[task.id] = task; flow.value = rows.values.toList() }
        override suspend fun delete(id: String) { rows.remove(id); flow.value = rows.values.toList() }
        override suspend fun copyTask(id: String, title: String) = Unit
        override fun observeConfigBase(anchorType: String, anchorId: String) = error("unused")
        override suspend fun createWithBindings(
            task: AutomationTask,
            overrides: com.mine.mio.core.model.AgentConfigOverrides,
            sessionAssistantId: String?,
        ) = error("unused")
        override suspend fun setScope(id: String, target: com.mine.mio.core.model.AutomationTarget) = error("unused")
        override suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int) = false
        override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?) = false
        override fun observeExecutionError(sessionId: String) = MutableStateFlow<String?>(null)
        override suspend fun recordRun(run: AutomationRun) = Unit
        override suspend fun deleteByAnchor(anchorId: String) = Unit
        override suspend fun sweepRuns(cutoff: Long) = Unit
    }

    @Test
    fun `cancels matching one-shot schedule on terminal event and ignores progress or other sessions`() = runBlocking {
        val tExact = AutomationTask(
            id = "sched-exact", title = "精确绑定", enabled = true,
            triggers = listOf(AutomationTrigger.After(300)),
            anchorType = "SESSION", anchorId = "s1", execution = ExecutionKind.SESSION_WAKE,
            prompt = "检查进度", cancelOnJobId = "job-1",
        )
        val tWild = tExact.copy(id = "sched-wild", cancelOnJobId = "*")
        val tOther = tExact.copy(id = "sched-other", anchorId = "s2", cancelOnJobId = "job-1")
        val repo = FakeRepo(listOf(tExact, tWild, tOther))
        val observer = ScheduleEventCancelObserver(repo)

        // PROGRESS 提醒不应触发取消
        observer.onEvent(AgentEvent("job-1", "s1", AgentEvent.Kind.PROGRESS, "仍在运行"))
        assertEquals(setOf("sched-exact", "sched-wild", "sched-other"), repo.rows.keys)

        // FINISHED 仅取消同会话的精确匹配与通配符任务
        observer.onEvent(AgentEvent("job-1", "s1", AgentEvent.Kind.FINISHED, "完成"))
        assertEquals(setOf("sched-other"), repo.rows.keys)
    }
}
