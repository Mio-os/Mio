package com.mine.minechat.core.designsystem.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 提示条存活/固定/展开契约（纯 JVM，不渲染）——2026-10-31 用户拍板的行为规格：
 * 红条不自动消失、点条身固定、固定条不被新提示顶掉、展开即固定。
 *
 * 失败模式全静默（条子悄悄消失 / 悄悄被顶掉），故逐条钉死而不是靠肉眼。
 */
class AppSnackbarStateTest {

    private fun AppSnackbarState.showError(msg: String) = show(msg, AppSnackbarType.Error)

    @Test
    fun `show 覆盖未固定条`() {
        val state = AppSnackbarState()
        state.show("第一条")
        state.show("第二条")
        assertEquals("第二条", state.current?.message)
        assertNull(state.queued)
    }

    @Test
    fun `固定条不被任何新提示顶掉 新提示排队并在关闭后补显`() {
        val state = AppSnackbarState()
        state.showError("失败：连接超时")
        state.pin()
        assertTrue(state.current!!.pinned)

        state.show("已复制", AppSnackbarType.Success)
        assertEquals("失败：连接超时", state.current?.message)
        assertEquals("已复制", state.queued?.message)

        state.dismiss()
        assertEquals("已复制", state.current?.message)
        assertNull(state.queued)
        assertFalse(state.current!!.pinned)
    }

    @Test
    fun `排队只留最新一条`() {
        val state = AppSnackbarState()
        state.showError("e1")
        state.pin()
        state.show("a")
        state.show("b")
        assertEquals("b", state.queued?.message)

        state.dismiss()
        assertEquals("b", state.current?.message)
    }

    @Test
    fun `展开即固定 再点回落`() {
        val state = AppSnackbarState()
        state.show("导入成功")
        state.toggleExpanded()
        assertTrue(state.current!!.expanded)
        assertTrue(state.current!!.pinned)

        state.toggleExpanded()
        assertFalse(state.current!!.expanded)
        // 收起不回退固定：用户已经享受过常驻，不该因为收文字就突然被计时带走
        assertTrue(state.current!!.pinned)
    }

    @Test
    fun `无排队时 dismiss 清空`() {
        val state = AppSnackbarState()
        state.show("提示")
        state.dismiss()
        assertNull(state.current)
        assertNull(state.queued)
    }

    @Test
    fun `存活策略 绿条计时 红条常驻 固定条常驻`() {
        val success = entryOf("绿", AppSnackbarType.Success)
        assertTrue(success.shouldAutoDismiss())

        val error = entryOf("红", AppSnackbarType.Error)
        assertFalse(error.shouldAutoDismiss())

        error.pinned = true
        assertFalse(error.shouldAutoDismiss())

        val pinnedSuccess = entryOf("绿-固定", AppSnackbarType.Success)
        pinnedSuccess.pinned = true
        assertFalse(pinnedSuccess.shouldAutoDismiss())
    }

    private fun entryOf(message: String, type: AppSnackbarType): AppSnackbarEntry {
        val state = AppSnackbarState()
        state.show(message, type)
        return state.current!!
    }
}
