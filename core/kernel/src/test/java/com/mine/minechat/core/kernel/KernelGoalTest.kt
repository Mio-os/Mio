package com.mine.minechat.core.kernel

import com.mine.minechat.core.model.Goal
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// goal 存储 / 恢复 / 遗忘。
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
    fun `Goal shouldContinue 判定`() {
        assertTrue(Goal(text = "t", turnCount = 0, maxTurns = 5).shouldContinue)
        assertTrue(Goal(text = "t", turnCount = 4, maxTurns = 5).shouldContinue)
        assertFalse(Goal(text = "t", turnCount = 5, maxTurns = 5).shouldContinue)
        assertFalse(Goal(text = "t", status = Goal.Status.COMPLETED, turnCount = 0, maxTurns = 5).shouldContinue)
        assertFalse(Goal(text = "t", status = Goal.Status.EXHAUSTED, turnCount = 0, maxTurns = 5).shouldContinue)
    }

    // ---- E1：用户取消 GOAL 轮 ⇒ goal 解除自动续跑（DSH goal-round-driver disarm 语义） ----

    // 永挂起的执行体：轮开跑即悬停，供取消测试造「在飞 GOAL 轮」。
    private class HangingExecutor : com.mine.minechat.core.agent.TurnExecutor {
        override suspend fun execute(
            request: com.mine.minechat.core.agent.TurnRequest,
            listener: com.mine.minechat.core.agent.AgentLoopListener,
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
            com.mine.minechat.core.agent.TurnRequest.Send(
                "s1",
                listOf(com.mine.minechat.core.model.ChatMessagePart.Text("q")),
                com.mine.minechat.core.model.RunSource.GOAL,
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
            com.mine.minechat.core.agent.TurnRequest.Send(
                "s1",
                listOf(com.mine.minechat.core.model.ChatMessagePart.Text("q")),
            ),
        )
        runCurrent()

        kernel.cancel(run)
        runCurrent()

        assertEquals(Goal.Status.ACTIVE, kernel.goalFor("s1").get("s1")?.status, "USER 轮取消不 disarm")
    }

    // ---- GoalContinuation：先提交后计数（submit 被拒不烧预算） ----

    @Test
    fun `续跑提交被拒时不烧预算（先提交后计数）`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        kernel.goalFor("s1").set("s1", Goal(text = "整理", maxTurns = 5))
        val continuation = GoalContinuation(kernel)
        var submitted = 0
        continuation.submitFn = { _, _, _ -> false } // 拒收（空文本/未装配）
        continuation.check("s1")
        assertEquals(0, kernel.goalFor("s1").get("s1")?.turnCount, "被拒的续跑不得计数")

        continuation.submitFn = { _, _, _ -> submitted++; true }
        continuation.check("s1")
        assertEquals(1, submitted)
        assertEquals(1, kernel.goalFor("s1").get("s1")?.turnCount, "受理才计数")
    }

    @Test
    fun `STOPPED 的 goal 不再续跑（disarm 后 check 直接返回）`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        kernel.goalFor("s1").set("s1", Goal(text = "整理", maxTurns = 5, status = Goal.Status.STOPPED))
        val continuation = GoalContinuation(kernel)
        var submitted = 0
        continuation.submitFn = { _, _, _ -> submitted++; true }
        continuation.check("s1")
        assertEquals(0, submitted, "STOPPED = 自动续跑已解除")
    }
}
