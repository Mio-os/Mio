package com.mine.mio.core.domain.coroutines

import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SuspendCatchingTest {

    @Test
    fun `正常值与普通异常分别包装为成功与失败`() {
        assertEquals(42, runSuspendCatching { 42 }.getOrNull())
        val fail = runSuspendCatching<Int> { error("boom") }
        assertTrue(fail.isFailure)
        assertEquals("boom", fail.exceptionOrNull()?.message)
    }

    @Test
    fun `CancellationException 必须原样重抛不得吞掉`() {
        assertThrows(CancellationException::class.java) {
            runSuspendCatching { throw CancellationException("cancelled") }
        }
    }
}
