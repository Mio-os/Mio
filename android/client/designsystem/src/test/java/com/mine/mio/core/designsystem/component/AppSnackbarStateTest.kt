package com.mine.mio.core.designsystem.component

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppSnackbarStateTest {
    @Test
    fun `相同提示去重并刷新代次 轻提示新来直接顶替`() {
        val state = AppSnackbarState()
        state.show("已保存", AppSnackbarType.Success)
        val first = requireNotNull(state.current)
        assertEquals(0, first.revision)

        state.show("已保存", AppSnackbarType.Success)
        assertSame(first, state.current)
        assertEquals(1, first.revision)
        assertEquals(1, state.queuedCount)

        state.show("已复制", AppSnackbarType.Success)
        assertEquals("已复制", state.current?.notice?.message)
        assertEquals(1, state.queuedCount)
    }

    @Test
    fun `错误提示保留并按队列补位 过期回调不能误伤下一条`() {
        val state = AppSnackbarState()
        state.show("HTTP 404", AppSnackbarType.Error)
        val error = requireNotNull(state.current)
        state.show("已保存", AppSnackbarType.Success)
        state.show("已保存", AppSnackbarType.Success)
        assertEquals(2, state.queuedCount, "队尾相同提示自动去重")

        state.openDetail(error)
        assertTrue(error.detailOpen)
        assertSame(error, state.current)

        state.closeDetail(error, dismissEntry = true)
        state.dismiss(error)
        state.openDetail(error)
        val next = requireNotNull(state.current)
        assertEquals("已保存", next.notice.message)
        assertFalse(next.detailOpen)

        state.dismiss(next)
        assertNull(state.current)
    }

    @Test
    fun `红绿到期都自动关闭`() = runTest {
        assertEquals(1_500L, AppSnackbarType.Success.durationMillis)
        assertEquals(5_000L, AppSnackbarType.Error.durationMillis)
        val expired = mutableListOf<AppSnackbarType>()
        for (type in AppSnackbarType.entries) {
            backgroundScope.launch {
                runSnackbarCountdown(type.durationMillis, MutableStateFlow(false), { testScheduler.currentTime }) {
                    expired += type
                }
            }
        }

        advanceTimeBy(1_499)
        assertTrue(expired.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(AppSnackbarType.Success), expired)
        advanceTimeBy(3_500)
        runCurrent()
        assertEquals(listOf(AppSnackbarType.Success, AppSnackbarType.Error), expired)
    }

    @Test
    fun `打开详情或拖拽暂停计时 恢复后继续剩余时间`() = runTest {
        val paused = MutableStateFlow(false)
        var expirations = 0
        backgroundScope.launch {
            runSnackbarCountdown(5_000, paused, { testScheduler.currentTime }) { expirations++ }
        }
        advanceTimeBy(2_000)
        paused.value = true
        runCurrent()
        advanceTimeBy(10_000)
        assertEquals(0, expirations)

        paused.value = false
        runCurrent()
        advanceTimeBy(2_999)
        assertEquals(0, expirations)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, expirations)
    }
}
