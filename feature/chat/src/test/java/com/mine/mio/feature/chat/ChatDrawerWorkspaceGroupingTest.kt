package com.mine.mio.feature.chat

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.WorkEnv
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 抽屉工作区分组契约单测（阶段四）：置顶跨工作区置顶、按工作区分组与折叠、日常兜底、挂载角色卡徽标透传。
class ChatDrawerWorkspaceGroupingTest {

    @Test
    fun `置顶置顶显示 其余按日常和工作区分组并支持折叠`() {
        val w1 = WorkEnv(id = "w1", name = "MineChat", createdAt = 10L)
        val w2 = WorkEnv(id = "w2", name = "空工作区", createdAt = 20L)
        val role = Assistant(id = "a1", name = "阿澄", avatar = "")
        val sessions = listOf(
            ChatSession(id = "s-pin", title = "置顶", pinned = true, updatedAt = 500L),
            ChatSession(id = "s-daily", title = "闲聊", updatedAt = 400L),
            ChatSession(id = "s-w1", title = "重构", assistantId = "a1", updatedAt = 600L, config = SessionConfig(workenvId = "w1")),
        )

        val expanded = groupSessionsByWorkspace(sessions, listOf(w1, w2), listOf(role), emptySet())
        assertEquals(listOf("s-pin", "ws:", "s-daily", "ws:w1", "s-w1", "ws:w2"), expanded.map { it.key })
        val pinnedItem = expanded[0] as SessionListItem.Item
        assertEquals(SessionSectionHeader.Pinned, pinnedItem.header)
        val w1Item = expanded[4] as SessionListItem.Item
        assertEquals("a1", w1Item.mountedAssistant?.id)

        val collapsedW1 = groupSessionsByWorkspace(sessions, listOf(w1, w2), listOf(role), collapsed = setOf("w1"))
        assertEquals(listOf("s-pin", "ws:", "s-daily", "ws:w1", "ws:w2"), collapsedW1.map { it.key })
        val headerW1 = collapsedW1[3] as SessionListItem.WorkspaceHeader
        assertTrue(headerW1.collapsed)
        assertEquals(1, headerW1.count)
    }

    @Test
    fun `无工作区时沿用日期分组且不渲染空工作区头`() {
        val sessions = listOf(
            ChatSession(id = "s1", title = "测试", updatedAt = 1_700_000_000_000L),
        )
        val items = groupSessionsByWorkspace(sessions, emptyList(), emptyList(), emptySet())
        assertEquals(1, items.size)
        val item = items.single() as SessionListItem.Item
        assertTrue(item.header is SessionSectionHeader.Date)
    }
}
