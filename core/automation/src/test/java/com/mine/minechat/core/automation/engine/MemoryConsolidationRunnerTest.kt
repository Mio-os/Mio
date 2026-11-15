package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 记忆沉淀 runner 契约（2026-11-09 v2 瘦身）：payload（Rounds 命中会话）→ 会话路；
// 时间/手动按锚分派（SESSION → 会话路，ASSISTANT → 批量，GLOBAL → 全域路，手动档 fullReview）；
// run 记真实终态（失败 / 跳过如实入账）。
class MemoryConsolidationRunnerTest {

    // 记录调用的假调度器（throwOnGlobal = consolidateGlobal 抛错，供失败态用例）
    private open class FakeScheduler(
        private val throwOnGlobal: Boolean = false,
        private val skipped: Boolean = false,
    ) : MemoryConsolidationScheduler {
        val calls = mutableListOf<String>()

        override suspend fun pendingTurns(sessionId: String): Int = 0

        override suspend fun consolidateSession(sessionId: String): MemoryConsolidationRun {
            calls += "consolidateSession($sessionId)"
            return MemoryConsolidationRun(scope = MemoryScope.session(sessionId), finishedAt = 0)
        }

        override suspend fun consolidateAssistant(assistantId: String) {
            calls += "consolidateAssistant($assistantId)"
        }

        override suspend fun consolidateGlobal(fullReview: Boolean, taskModelId: String): MemoryConsolidationRun {
            if (throwOnGlobal) throw IllegalStateException("boom")
            calls += "consolidateGlobal(fullReview=$fullReview, model=$taskModelId)"
            return if (skipped) {
                MemoryConsolidationRun(scope = MemoryScope.global(), finishedAt = 0, skippedReason = "无待整理内容")
            } else {
                MemoryConsolidationRun(scope = MemoryScope.global(), finishedAt = 0)
            }
        }

        override suspend fun organize(scope: MemoryScope) {
            calls += "organize"
        }

        override suspend fun sweepDerived(cutoff: Long) {
            calls += "sweepDerived"
        }

        override fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus> = flowOf()
    }

    private fun task(anchorType: String = "GLOBAL", modelId: String = "") = AutomationTask(
        id = MemoryConsolidationRunner.TASK_ID,
        title = "记忆沉淀",
        prompt = "",
        triggers = listOf(AutomationTrigger.Rounds(6)),
        anchorType = anchorType,
        anchorId = if (anchorType == "SESSION") "s1" else if (anchorType == "ASSISTANT") "a1" else "",
        execution = ExecutionKind.CHILD,
        modelId = modelId,
    )

    @Test
    fun `payload 命中会话走会话路`() = runBlocking {
        val scheduler = FakeScheduler()
        MemoryConsolidationRunner(scheduler).execute(task(), source = TriggerSource.ROUNDS, payload = "s9")
        assertEquals(listOf("consolidateSession(s9)"), scheduler.calls, "Rounds 命中会话 = 会话路")
    }

    @Test
    fun `无载荷按锚分派且手动档全库整理`() = runBlocking {
        val scheduler = FakeScheduler()
        val runner = MemoryConsolidationRunner(scheduler)
        // GLOBAL 锚 + 时间触发 = 全域路（非全库）
        runner.execute(task(), source = TriggerSource.TIME, payload = null)
        // GLOBAL 锚 + 手动档 = 全库整理（fullReview = true）
        runner.execute(task(), source = TriggerSource.MANUAL, payload = null)
        // SESSION 锚 = 会话路；ASSISTANT 锚 = 批量
        runner.execute(task("SESSION"), source = TriggerSource.MANUAL, payload = null)
        runner.execute(task("ASSISTANT"), source = TriggerSource.MANUAL, payload = null)
        assertEquals(
            listOf(
                "consolidateGlobal(fullReview=false, model=)",
                "consolidateGlobal(fullReview=true, model=)",
                "consolidateSession(s1)",
                "consolidateAssistant(a1)",
            ),
            scheduler.calls,
        )
    }

    @Test
    fun `任务三件套模型透传全局路`() = runBlocking {
        val scheduler = FakeScheduler()
        MemoryConsolidationRunner(scheduler).execute(task(modelId = "m1"), source = TriggerSource.TIME, payload = null)
        assertTrue(scheduler.calls.single().contains("model=m1"), "任务模型绑定透传")
    }

    @Test
    fun `调度器抛错记失败态不炸`() = runBlocking {
        val scheduler = FakeScheduler(throwOnGlobal = true)
        val run = MemoryConsolidationRunner(scheduler).execute(task(), source = TriggerSource.MANUAL, payload = null)
        assertEquals(AutomationRunStatus.FAILED, run.status)
        assertTrue(run.error!!.contains("boom"), "错误文本可读")
    }

    @Test
    fun `跳过与失败如实入账`() = runBlocking {
        val skipped = MemoryConsolidationRunner(FakeScheduler(skipped = true))
            .execute(task(), source = TriggerSource.TIME, payload = null)
        assertEquals(AutomationRunStatus.SKIPPED, skipped.status, "无待整理 = SKIPPED")
        val failed = MemoryConsolidationRunner(FakeScheduler(throwOnGlobal = true))
            .execute(task(), source = TriggerSource.TIME, payload = null)
        assertEquals(AutomationRunStatus.FAILED, failed.status)
    }
}
