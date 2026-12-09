package com.mine.mio.feature.chat

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.WorkEnv
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 抽屉双胶囊工作区切换与会话过滤契约单测：
// 工作区选项统计与排序、按当前工作区严格过滤会话、置顶+日期分组、挂载角色卡徽标透传。
class ChatDrawerWorkspaceGroupingTest {

    @Test
    fun `工作区选项包含日常并统计各自会话数`() {
        val w1 = WorkEnv(id = "w1", name = "MineChat", hostPath = "/work/mio", createdAt = 10L)
        val w2 = WorkEnv(id = "w2", name = "空工作区", createdAt = 20L)
        val sessions = listOf(
            ChatSession(id = "s-daily", title = "闲聊", updatedAt = 400L),
            ChatSession(id = "s-orphan", title = "已删工作区回退日常", updatedAt = 300L, config = SessionConfig(workenvId = "gone")),
            ChatSession(id = "s-w1", title = "重构", updatedAt = 600L, config = SessionConfig(workenvId = "w1")),
        )

        val options = buildWorkspaceOptions(sessions, listOf(w1, w2))
        assertEquals(listOf("", "w1", "w2"), options.map { it.id })
        assertTrue(options[0].isDaily)
        assertEquals(2, options[0].sessionCount)
        assertEquals(1, options[1].sessionCount)
        assertEquals("/work/mio", options[1].hostPath)
        assertEquals(0, options[2].sessionCount)
    }

    @Test
    fun `列表只展示当前选中工作区的会话并按置顶和日期分组`() {
        val w1 = WorkEnv(id = "w1", name = "MineChat", createdAt = 10L)
        val role = Assistant(id = "a1", name = "阿澄", avatar = "")
        val sessions = listOf(
            ChatSession(id = "s-pin", title = "置顶日常", pinned = true, updatedAt = 1_700_000_000_000L),
            ChatSession(id = "s-daily", title = "普通日常", updatedAt = 1_700_000_000_000L),
            ChatSession(id = "s-w1", title = "重构", assistantId = "a1", updatedAt = 1_700_000_000_000L, config = SessionConfig(workenvId = "w1")),
        )

        val dailyItems = filterSessionsForWorkspace(sessions, listOf(w1), listOf(role), workspaceId = "")
        assertEquals(listOf("s-pin", "s-daily"), dailyItems.map { it.key })
        assertEquals(SessionSectionHeader.Pinned, (dailyItems[0] as SessionListItem.Item).header)
        assertTrue((dailyItems[1] as SessionListItem.Item).header is SessionSectionHeader.Date)

        val w1Items = filterSessionsForWorkspace(sessions, listOf(w1), listOf(role), workspaceId = "w1")
        assertEquals(listOf("s-w1"), w1Items.map { it.key })
        val item = w1Items.single() as SessionListItem.Item
        assertEquals("a1", item.mountedAssistant?.id)
        assertTrue(item.header is SessionSectionHeader.Date)
    }
}
