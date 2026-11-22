package com.mine.minechat.core.designsystem.component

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
    fun `前三条入栈 超出的等待并按顺序补位`() {
        val state = AppSnackbarState()
        for (message in listOf("第一条", "第二条", "第三条", "第四条")) {
            state.show(message, AppSnackbarType.Success)
        }
        assertEquals(listOf("第一条", "第二条", "第三条"), (0..2).map { state.layerAt(it)?.notice?.message })
        assertNull(state.layerAt(3))

        state.dismiss(requireNotNull(state.current))
        assertEquals(listOf("第二条", "第三条", "第四条"), (0..2).map { state.layerAt(it)?.notice?.message })
    }

    @Test
    fun `过期的回调不能关闭或展开下一条`() {
        val state = AppSnackbarState()
        state.show("HTTP 404", AppSnackbarType.Error)
        val error = requireNotNull(state.current)
        state.show("已保存", AppSnackbarType.Success)
        val success = requireNotNull(state.layerAt(1))

        state.toggleExpanded(error)
        assertTrue(error.expanded)
        assertSame(error, state.current)

        state.dismiss(error)
        state.dismiss(error)
        state.toggleExpanded(error)
        assertSame(success, state.current)
        assertFalse(success.expanded)
        state.dismiss(success)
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
    fun `详情暂停计时 收起后继续剩余时间`() = runTest {
        val expanded = MutableStateFlow(false)
        var expirations = 0
        backgroundScope.launch {
            runSnackbarCountdown(5_000, expanded, { testScheduler.currentTime }) { expirations++ }
        }
        advanceTimeBy(2_000)
        expanded.value = true
        runCurrent()
        advanceTimeBy(10_000)
        assertEquals(0, expirations)

        expanded.value = false
        runCurrent()
        advanceTimeBy(2_999)
        assertEquals(0, expirations)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, expirations)
    }
}
