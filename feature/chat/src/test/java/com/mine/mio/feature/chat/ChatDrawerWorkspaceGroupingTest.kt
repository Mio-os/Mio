package com.mine.mio.feature.chat

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.Workspace
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 抽屉工作区切换、独立稳定分区头与按工作区隔离删除回落契约单测。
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
    fun `列表只展示当前选中工作区的会话并产出独立稳定分区头`() {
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
                id = "s-def-1",
                title = "普通会话一",
                updatedAt = 1_700_000_000_000L,
                config = SessionConfig(workspaceId = "default"),
            ),
            ChatSession(
                id = "s-def-2",
                title = "普通会话二",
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
        assertEquals(SessionSectionHeader.Pinned, (defaultItems[0] as SessionListItem.Header).header)
        assertEquals("s-pin", (defaultItems[1] as SessionListItem.Item).session.id)
        val dateHeaderBefore = defaultItems[2] as SessionListItem.Header
        assertTrue(dateHeaderBefore.header is SessionSectionHeader.Date)
        assertEquals("s-def-1", (defaultItems[3] as SessionListItem.Item).session.id)
        assertEquals("s-def-2", (defaultItems[4] as SessionListItem.Item).session.id)

        // 删除该日期分组首条会话后，日期头 key 与位置保持完全一致，不重建不闪烁
        val afterDeleteFirst = filterSessionsForWorkspace(
            sessions.filterNot { it.id == "s-def-1" },
            listOf(wDefault, w1),
            listOf(role),
            workspaceId = "default",
        )
        assertEquals(dateHeaderBefore.key, afterDeleteFirst[2].key)
        assertEquals("s-def-2", (afterDeleteFirst[3] as SessionListItem.Item).session.id)

        val w1Items = filterSessionsForWorkspace(sessions, listOf(wDefault, w1), listOf(role), workspaceId = "w1")
        assertEquals(2, w1Items.size)
        assertTrue((w1Items[0] as SessionListItem.Header).header is SessionSectionHeader.Date)
        val item = w1Items[1] as SessionListItem.Item
        assertEquals("s-w1", item.session.id)
        assertEquals("a1", item.mountedAssistant?.id)
    }

    @Test
    fun `删除会话只在当前工作区内回落，删空绝不跨区跳回默认工作区`() {
        val sessions = listOf(
            ChatSession(id = "d1", title = "默认1", config = SessionConfig(workspaceId = "default")),
            ChatSession(id = "d2", title = "默认2", config = SessionConfig(workspaceId = "default")),
            ChatSession(id = "w1", title = "自定义1", config = SessionConfig(workspaceId = "ws-custom")),
            ChatSession(id = "w2", title = "自定义2", config = SessionConfig(workspaceId = "ws-custom")),
        )

        // 自定义工作区删掉一条 → 回落同工作区另一条
        assertEquals("w2", selectDeletionFallback(sessions, listOf("w1"), activeWorkspaceId = "ws-custom"))
        // 自定义工作区全部删完 → 返回 null（进入懒创建空态，绝不跳去默认工作区 d1/d2）
        assertNull(selectDeletionFallback(sessions, listOf("w1", "w2"), activeWorkspaceId = "ws-custom"))
        // 默认工作区全部删完 → 同样返回 null（绝不跨去自定义工作区）
        assertNull(selectDeletionFallback(sessions, listOf("d1", "d2"), activeWorkspaceId = "default"))
    }
}
