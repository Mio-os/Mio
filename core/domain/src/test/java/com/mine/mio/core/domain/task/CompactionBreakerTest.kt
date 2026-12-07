package com.mine.mio.core.domain.task

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 自动压缩熔断（第三层保障）：连续失败 / 压后仍越线 各 3 次暂停；成功清零；手动不受限（由调用方保证）。
class CompactionBreakerTest {

    @Test
    fun `连续失败三次暂停自动`() {
        val breaker = CompactionBreaker()
        assertFalse(breaker.isPaused("s"))
        breaker.noteAutoFailure("s")
        breaker.noteAutoFailure("s")
        assertFalse(breaker.isPaused("s"))
        breaker.noteAutoFailure("s")
        assertTrue(breaker.isPaused("s"))
        assertNotNull(breaker.pausedReason("s"))
    }

    @Test
    fun `成功清零失败与越线计数`() {
        val breaker = CompactionBreaker()
        breaker.noteAutoFailure("s")
        breaker.noteAutoFailure("s")
        breaker.noteAutoSuccess("s")
        breaker.noteAutoFailure("s")
        breaker.noteAutoFailure("s")
        assertFalse(breaker.isPaused("s"), "成功一次后计数应清零")
    }

    @Test
    fun `压后仍越线三次暂停自动`() {
        val breaker = CompactionBreaker()
        repeat(3) { breaker.noteStillOver("s") }
        assertTrue(breaker.isPaused("s"))
        assertTrue(breaker.pausedReason("s")!!.contains("仍越线"))
    }

    @Test
    fun `clear 解除暂停`() {
        val breaker = CompactionBreaker()
        repeat(3) { breaker.noteAutoFailure("s") }
        breaker.clear("s")
        assertFalse(breaker.isPaused("s"))
        assertNull(breaker.pausedReason("s"))
    }

    @Test
    fun `会话隔离`() {
        val breaker = CompactionBreaker()
        repeat(3) { breaker.noteAutoFailure("s1") }
        assertTrue(breaker.isPaused("s1"))
        assertFalse(breaker.isPaused("s2"))
    }
}
