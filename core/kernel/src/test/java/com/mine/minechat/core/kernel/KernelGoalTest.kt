package com.mine.minechat.core.kernel

import com.mine.minechat.core.model.Goal
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** P5：goal 存储 / 恢复 / 遗忘。 */
class KernelGoalTest {

    @Test
    fun `goalFor 读写与清除`() = runTest {
        val kernel = AgentKernel<String>(backgroundScope, { _, _ -> throw IllegalStateException("不应执行") })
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
        val kernel = AgentKernel<String>(backgroundScope, { _, _ -> throw IllegalStateException("不应执行") })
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
}
