package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// QuestionBus 契约单测（#72 M4）：挂起等作答 / 取消传播撤卡 / 未知 id 静默忽略 / 排队队首。
class QuestionBusTest {

    private fun question(id: String) = PendingQuestion(id, "选哪个？", listOf("A", "B").map { QuestionOption(it) }, multiSelect = false, createdAt = 0L)

    @Test
    fun `挂起等作答`() = runBlocking {
        val bus = QuestionBusImpl()
        val asking = launch { }
        val job = async { bus.ask(question("q1")) }
        // 挂卡后从 pending 可见
        withTimeout(1_000) {
            while (bus.pending.value.isEmpty()) kotlinx.coroutines.delay(10)
        }
        assertEquals(1, bus.pending.value.size)
        launch { bus.answer("", "q1", "A 方案") }
        assertEquals("A 方案", job.await())
        assertTrue(bus.pending.value.isEmpty(), "作答后撤卡")
    }

    @Test
    fun `取消传播撤卡`() = runBlocking {
        val bus = QuestionBusImpl()
        val job = launch { bus.ask(question("q2")) }
        withTimeout(1_000) {
            while (bus.pending.value.isEmpty()) kotlinx.coroutines.delay(10)
        }
        job.cancelAndJoin()
        assertTrue(bus.pending.value.isEmpty(), "取消后撤卡（用户点停止 = 问题作废）")
    }

    @Test
    fun `未知 id 作答静默忽略`() {
        val bus = QuestionBusImpl()
        bus.answer("", "ghost", "没人等")
        assertTrue(bus.pending.value.isEmpty())
    }

    @Test
    fun `多卡排队保序`() = runBlocking {
        val bus = QuestionBusImpl()
        val jobs = listOf("q1", "q2").map { id -> async { bus.ask(question(id)) } }
        withTimeout(1_000) {
            while (bus.pending.value.size < 2) kotlinx.coroutines.delay(10)
        }
        assertEquals(listOf("q1", "q2"), bus.pending.value.map { it.id }, "排队序 = 挂起序")
        bus.answer("", "q1", "一")
        bus.answer("", "q2", "二")
        assertEquals(listOf("一", "二"), jobs.map { it.await() })
    }
}
