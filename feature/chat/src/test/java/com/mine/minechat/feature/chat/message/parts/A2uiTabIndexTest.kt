package com.mine.minechat.feature.chat.message.parts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// Tabs 选中下标钳制契约（2026-11-14 自研 Tabs 渲染器随行）：
// 卡片 updateComponents 换面时 tabs 可能变短——官方渲染器靠 rememberSaveable + coerceIn 兜越界，
// 自研件必须同语义，否则 selected 停在旧下标、tabs[index] 直接 IndexOutOfBounds（画卡即崩）。
class A2uiTabIndexTest {

    @Test
    fun `合法下标原样返回`() {
        assertEquals(0, a2uiTabIndex(0, 5))
        assertEquals(2, a2uiTabIndex(2, 5))
        assertEquals(4, a2uiTabIndex(4, 5))
    }

    @Test
    fun `卡片换面后 tabs 变短——下标钳回末位（崩溃回归）`() {
        // 旧面 5 个 tab 选中第 4 个，新面只剩 2 个：不钳即 IndexOutOfBounds
        assertEquals(1, a2uiTabIndex(4, 2), "越界钳到末位 1")
        assertEquals(0, a2uiTabIndex(3, 1), "单 tab 面恒 0")
    }

    @Test
    fun `负下标钳到 0`() {
        assertEquals(0, a2uiTabIndex(-1, 3))
        assertEquals(0, a2uiTabIndex(Int.MIN_VALUE, 3))
    }

    @Test
    fun `空表返回 0 不抛`() {
        assertEquals(0, a2uiTabIndex(0, 0))
        assertEquals(0, a2uiTabIndex(7, 0))
    }
}
