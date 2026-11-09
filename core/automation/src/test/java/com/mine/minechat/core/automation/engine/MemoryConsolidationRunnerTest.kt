package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.model.AutomationEvent
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 记忆沉淀 runner 契约（2026-11-09 D2 归一）：按事件名回调调度器对应方法；手动档 = 全域整理。
class MemoryConsolidationRunnerTest {

    // 记录调用的假调度器（throwOnAppHidden = onAppHidden 抛错，供失败态用例）
    private open class FakeScheduler(private val throwOnAppHidden: Boolean = false) : MemoryConsolidationScheduler {
        val calls = mutableListOf<String>()

        override fun onTurnFinished(sessionId: String) {
            calls += "onTurnFinished($sessionId)"
        }

        override fun onConversationLeft(sessionId: String) {
            calls += "onConversationLeft($sessionId)"
        }

        override fun onContextCompacted(sessionId: String) {
            calls += "onContextCompacted($sessionId)"
        }

        override fun onAppHidden() {
            if (throwOnAppHidden) throw IllegalStateException("boom")
            calls += "onAppHidden"
        }

        override suspend fun resumePending() {
            calls += "resumePending"
        }

        override fun organize(scope: MemoryScope) {
            calls += "organize"
        }

        override suspend fun sweepDerived(cutoff: Long) {
            calls += "sweepDerived"
        }

        override fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus> = flowOf()
    }

    private fun task() = AutomationTask(
        id = MemoryConsolidationRunner.TASK_ID,
        title = "记忆沉淀",
        prompt = "",
        trigger = AutomationTrigger.Event(
            setOf(
                AutomationEvent.TURN_FINISHED, AutomationEvent.SESSION_LEFT,
                AutomationEvent.CONTEXT_COMPACTED, AutomationEvent.APP_HIDDEN, AutomationEvent.APP_STARTED,
            ),
        ),
        anchorType = "GLOBAL",
        anchorId = "",
    )

    @Test
    fun `事件档按事件名回调对应方法`() = runTest {
        val scheduler = FakeScheduler()
        val runner = MemoryConsolidationRunner(scheduler)
        runner.execute(task(), AutomationEvent.TURN_FINISHED, "s1")
        runner.execute(task(), AutomationEvent.SESSION_LEFT, "s2")
        runner.execute(task(), AutomationEvent.CONTEXT_COMPACTED, "s3")
        runner.execute(task(), AutomationEvent.APP_HIDDEN, null)
        runner.execute(task(), AutomationEvent.APP_STARTED, null)
        assertEquals(
            listOf(
                "onTurnFinished(s1)", "onConversationLeft(s2)", "onContextCompacted(s3)",
                "onAppHidden", "resumePending",
            ),
            scheduler.calls,
            "五事件各回调对应方法，载荷即 sessionId",
        )
    }

    @Test
    fun `手动档走全域整理且记完成态`() = runTest {
        val scheduler = FakeScheduler()
        val run = MemoryConsolidationRunner(scheduler).execute(task(), event = null, payload = null)
        assertEquals("organize", scheduler.calls.single(), "手动档 = organize(GLOBAL)")
        assertEquals(AutomationRunStatus.COMPLETED, run.status)
    }

    @Test
    fun `调度器抛错记失败态不炸`() = runTest {
        val scheduler = FakeScheduler(throwOnAppHidden = true)
        val run = MemoryConsolidationRunner(scheduler).execute(task(), AutomationEvent.APP_HIDDEN, null)
        assertEquals(AutomationRunStatus.FAILED, run.status)
        assertTrue(run.error!!.contains("boom"), "错误文本可读")
    }
}
