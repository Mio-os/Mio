package com.mine.mio.core.kernel

import com.mine.mio.core.model.Goal
import com.mine.mio.core.domain.tool.CompletionExpiry
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// goal 存储 / 恢复 / 遗忘。
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class KernelGoalTest {

    @Test
    fun `goalFor 读写与清除`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        val access = kernel.goalFor("s1")

        assertNull(access.get("s1"))
        access.set("s1", Goal(text = "整理知识库", maxTurns = 5))
        assertEquals("整理知识库", access.get("s1")?.text)
        assertEquals(Goal.Status.ACTIVE, access.get("s1")?.status)

        access.set("s1", null)
        assertNull(access.get("s1"))
    }

    @Test
    fun `forget 清掉 goal`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        kernel.goalFor("s1").set("s1", Goal(text = "test"))
        kernel.forget("s1")
        assertNull(kernel.goalFor("s1").get("s1"))
    }

    @Test
    fun `goal 持久化往返（FileKernelStore）`() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("goal-test").toFile()
        val io = kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)
        val store = FileKernelStore(dir, backgroundScope, io)
        store.saveGoal("s1", Goal(text = "整理知识库", status = Goal.Status.ACTIVE, turnCount = 3, maxTurns = 8))
        runCurrent()

        val loaded = FileKernelStore(dir, backgroundScope, io).load()
        val goal = loaded.goals["s1"]
        assertEquals("整理知识库", goal?.text)
        assertEquals(Goal.Status.ACTIVE, goal?.status)
        assertEquals(3, goal?.turnCount)
        assertEquals(8, goal?.maxTurns)
    }

    @Test
    fun `goal null 清除持久化`() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("goal-del").toFile()
        val io = kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)
        val store = FileKernelStore(dir, backgroundScope, io)
        store.saveGoal("s1", Goal(text = "test"))
        runCurrent()
        store.saveGoal("s1", null)
        runCurrent()

        val loaded = FileKernelStore(dir, backgroundScope, io).load()
        assertTrue("s1" !in loaded.goals)
    }

    @Test
    fun `目标完成五分钟后清除文件和投影`() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("goal-expiry").toFile()
        val store = FileKernelStore(dir, backgroundScope, kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        val kernel = AgentKernel(backgroundScope, store) { currentTime }
        val current = kernel.observeGoal("s1")
        val access = kernel.goalFor("s1")
        access.set("s1", Goal("A", Goal.Status.COMPLETED))
        val completed = requireNotNull(current.value)
        assertEquals(0L, completed.completedAt)
        advanceTimeBy(CompletionExpiry.RETENTION_MS - 1)
        assertTrue(access.compareAndSet("s1", completed, completed.copy(status = Goal.Status.COMPLETED)))
        assertEquals(completed, current.value)
        advanceTimeBy(1)
        runCurrent()
        assertNull(current.value)
        assertNull(access.get("s1"))
        assertFalse(dir.resolve("goals/s1.goal.json").exists())
    }

    @Test
    fun `重设目标撤销旧到期任务与旧完成写回`() = runTest {
        val kernel = AgentKernel(backgroundScope, nowMs = { currentTime })
        val access = kernel.goalFor("s1")
        val stopped = kernel.goalFor("s2")
        val exhausted = kernel.goalFor("s3")
        access.set("s1", Goal("A", Goal.Status.COMPLETED))
        stopped.set("s2", Goal("B", Goal.Status.STOPPED))
        exhausted.set("s3", Goal("C", Goal.Status.EXHAUSTED))
        val previous = requireNotNull(access.get("s1"))
        advanceTimeBy(CompletionExpiry.RETENTION_MS - 1)
        access.set("s1", Goal("A"))
        assertFalse(access.compareAndSet("s1", previous, previous))
        advanceTimeBy(1)
        runCurrent()
        assertEquals(Goal.Status.ACTIVE, access.get("s1")?.status)
        assertEquals(Goal.Status.STOPPED, stopped.get("s2")?.status)
        assertEquals(Goal.Status.EXHAUSTED, exhausted.get("s3")?.status)
    }

    @Test
    fun `恢复补清已到期目标且保留旧完成目标五分钟`() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("goal-expiry-recover").toFile()
        val io = kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)
        val oldStore = FileKernelStore(dir, backgroundScope, io)
        oldStore.saveGoal("expired", Goal("A", Goal.Status.COMPLETED, completedAt = 0L))
        oldStore.saveGoal("legacy", Goal("B", Goal.Status.COMPLETED))
        runCurrent()
        val restored = AgentKernel(backgroundScope, FileKernelStore(dir, backgroundScope, io)) {
            CompletionExpiry.RETENTION_MS + currentTime
        }
        restored.recover()
        val current = restored.observeGoal("legacy")
        assertEquals(CompletionExpiry.RETENTION_MS, current.value?.completedAt)
        assertNull(restored.observeGoal("expired").value)
        assertFalse(dir.resolve("goals/expired.goal.json").exists())
        val legacy = dir.resolve("goals/legacy.goal.json")
        assertTrue(legacy.readText().contains("\"completedAt\""))
        advanceTimeBy(CompletionExpiry.RETENTION_MS)
        runCurrent()
        assertNull(current.value)
        assertFalse(legacy.exists())
    }

    @Test
    fun `Goal shouldContinue 判定`() {
        assertTrue(Goal(text = "t", turnCount = 99, maxTurns = 0).shouldContinue, "maxTurns=0 表示不限轮次")
        assertTrue(Goal(text = "t", turnCount = 0, maxTurns = 5).shouldContinue)
        assertTrue(Goal(text = "t", turnCount = 4, maxTurns = 5).shouldContinue)
        assertFalse(Goal(text = "t", turnCount = 5, maxTurns = 5).shouldContinue)
        assertFalse(Goal(text = "t", status = Goal.Status.COMPLETED, turnCount = 0, maxTurns = 5).shouldContinue)
        assertFalse(Goal(text = "t", status = Goal.Status.EXHAUSTED, turnCount = 0, maxTurns = 5).shouldContinue)
    }

    // ---- E1：用户取消 GOAL 轮 ⇒ goal 解除自动续跑（DSH goal-round-driver disarm 语义） ----

    // 永挂起的执行体：轮开跑即悬停，供取消测试造「在飞 GOAL 轮」。
    private class HangingExecutor : com.mine.mio.core.agent.TurnExecutor {
        override suspend fun execute(
            request: com.mine.mio.core.agent.TurnRequest,
            listener: com.mine.mio.core.agent.AgentLoopListener,
        ) {
            listener.onTurnStart(1)
            kotlinx.coroutines.awaitCancellation()
        }
    }

    @Test
    fun `取消 GOAL 轮后 goal 转 STOPPED（disarm，本体保留）`() = runTest {
        val kernel = AgentKernel(backgroundScope).also { it.executor = HangingExecutor() }
        kernel.goalFor("s1").set("s1", Goal(text = "整理知识库", maxTurns = 5))
        val run = kernel.submit(
            com.mine.mio.core.agent.TurnRequest.Send(
                "s1",
                listOf(com.mine.mio.core.model.ChatMessagePart.Text("q")),
                com.mine.mio.core.model.RunSource.GOAL,
            ),
        )
        runCurrent()

        kernel.cancel(run)
        runCurrent()

        val goal = kernel.goalFor("s1").get("s1")
        assertEquals(Goal.Status.STOPPED, goal?.status, "用户停止解除自动续跑")
        assertEquals("整理知识库", goal?.text, "goal 本体保留（durable phase 不动，重新 goal_set 才恢复）")
    }

    @Test
    fun `取消非 GOAL 轮不碰 goal（普通会话停止不误伤）`() = runTest {
        val kernel = AgentKernel(backgroundScope).also { it.executor = HangingExecutor() }
        kernel.goalFor("s1").set("s1", Goal(text = "整理知识库", maxTurns = 5))
        val run = kernel.submit(
            com.mine.mio.core.agent.TurnRequest.Send(
                "s1",
                listOf(com.mine.mio.core.model.ChatMessagePart.Text("q")),
            ),
        )
        runCurrent()

        kernel.cancel(run)
        runCurrent()

        assertEquals(Goal.Status.ACTIVE, kernel.goalFor("s1").get("s1")?.status, "USER 轮取消不 disarm")
    }

    // ---- GoalRoundDriverPlugin：先提交后计数（submit 被拒不烧预算） ----

    private fun goalHost(
        kernel: AgentKernel,
        onSubmit: (String, List<com.mine.mio.core.model.ChatMessagePart>, com.mine.mio.core.model.RunContext) -> Boolean,
    ) = object : com.mine.mio.core.domain.harness.GoalContinuationHost {
        override fun isSendHeld(sessionId: String) = kernel.isSendHeld(sessionId)
        override fun goalFor(sessionId: String) = kernel.goalFor(sessionId)
        override fun submitGoalTurn(
            sessionId: String,
            parts: List<com.mine.mio.core.model.ChatMessagePart>,
            context: com.mine.mio.core.model.RunContext,
        ) = onSubmit(sessionId, parts, context)
    }

    @Test
    fun `续跑提交被拒时不烧预算（先提交后计数）`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        kernel.goalFor("s1").set("s1", Goal(text = "整理", maxTurns = 5), com.mine.mio.core.model.RunContext.user("s1"))
        var submitted = 0
        com.mine.mio.core.domain.harness.GoalRoundDriverPlugin.checkAndAdvance(
            goalHost(kernel) { _, _, _ -> false },
            "s1",
        )
        assertEquals(0, kernel.goalFor("s1").get("s1")?.turnCount, "被拒的续跑不得计数")

        com.mine.mio.core.domain.harness.GoalRoundDriverPlugin.checkAndAdvance(
            goalHost(kernel) { _, _, _ -> submitted++; true },
            "s1",
        )
        assertEquals(1, submitted)
        assertEquals(1, kernel.goalFor("s1").get("s1")?.turnCount, "受理才计数")
    }

    @Test
    fun `STOPPED 的 goal 不再续跑（disarm 后 check 直接返回）`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        kernel.goalFor("s1").set("s1", Goal(text = "整理", maxTurns = 5, status = Goal.Status.STOPPED))
        var submitted = 0
        com.mine.mio.core.domain.harness.GoalRoundDriverPlugin.checkAndAdvance(
            goalHost(kernel) { _, _, _ -> submitted++; true },
            "s1",
        )
        assertEquals(0, submitted, "STOPPED = 自动续跑已解除")
    }
}
