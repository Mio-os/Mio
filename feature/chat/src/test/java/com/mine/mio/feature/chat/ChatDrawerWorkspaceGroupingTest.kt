package com.mine.mio.feature.chat

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.Workspace
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 抽屉工作区切换与会话过滤契约单测：
// 纯真实工作区列表（无虚拟日常分组）、按当前工作区严格过滤会话、置顶+日期分组、挂载角色卡徽标透传。
class ChatDrawerWorkspaceGroupingTest {

    @Test
    fun `工作区选项按活跃时间排序且不包含虚拟日常分组`() {
        val w1 = Workspace(id = "default", name = "默认工作区", path = "/storage/emulated/0/Mio", createdAt = 10L)
        val w2 = Workspace(id = "w2", name = "MineChat", path = "/work/mio", createdAt = 20L)
        val sessions = listOf(
            ChatSession(id = "s-1", title = "闲聊", updatedAt = 400L, config = SessionConfig(workspaceId = "default")),
            ChatSession(id = "s-2", title = "重构", updatedAt = 600L, config = SessionConfig(workspaceId = "w2")),
        )

        val options = buildWorkspaceOptions(sessions, listOf(w1, w2))
        assertEquals(listOf("w2", "default"), options.map { it.id })
        assertEquals("/work/mio", options[0].path)
        assertEquals("/storage/emulated/0/Mio", options[1].path)
    }

    @Test
    fun `列表只展示当前选中工作区的会话并按置顶和日期分组`() {
        val wDefault = Workspace(id = "default", name = "默认工作区", path = "/storage/emulated/0/Mio", createdAt = 10L)
        val w1 = Workspace(id = "w1", name = "MineChat", path = "/work/mio", createdAt = 20L)
        val role = Assistant(id = "a1", name = "阿澄", avatar = "")
        val sessions = listOf(
            ChatSession(
                id = "s-pin",
                title = "置顶会话",
                pinned = true,
                updatedAt = 1_700_000_000_000L,
                config = SessionConfig(workspaceId = "default"),
            ),
            ChatSession(
                id = "s-def",
                title = "普通会话",
                updatedAt = 1_700_000_000_000L,
                config = SessionConfig(workspaceId = "default"),
            ),
            ChatSession(
                id = "s-w1",
                title = "重构",
                assistantId = "a1",
                updatedAt = 1_700_000_000_000L,
                config = SessionConfig(workspaceId = "w1"),
            ),
        )

        val defaultItems = filterSessionsForWorkspace(sessions, listOf(wDefault, w1), listOf(role), workspaceId = "default")
        assertEquals(listOf("s-pin", "s-def"), defaultItems.map { it.key })
        assertEquals(SessionSectionHeader.Pinned, (defaultItems[0] as SessionListItem.Item).header)
        assertTrue((defaultItems[1] as SessionListItem.Item).header is SessionSectionHeader.Date)

        val w1Items = filterSessionsForWorkspace(sessions, listOf(wDefault, w1), listOf(role), workspaceId = "w1")
        assertEquals(listOf("s-w1"), w1Items.map { it.key })
        val item = w1Items.single() as SessionListItem.Item
        assertEquals("a1", item.mountedAssistant?.id)
        assertTrue(item.header is SessionSectionHeader.Date)
    }
}
