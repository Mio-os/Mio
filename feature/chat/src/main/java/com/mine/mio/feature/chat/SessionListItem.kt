package com.mine.mio.feature.chat

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import java.time.LocalDate

// 会话分组头（附着在各分区首条会话上随整行共进退，避免独立 header item 与末条会话同帧删除时 LazyColumn 重锚卡顿）。
sealed interface SessionSectionHeader {
    data object Pinned : SessionSectionHeader
    data class Date(val date: LocalDate) : SessionSectionHeader
}

// 抽屉列表项模型：当前工作区内的会话行（可选附着置顶/日期头及挂载角色卡徽标）。
sealed interface SessionListItem {
    val key: String

    data class Item(
        val session: ChatSession,
        val header: SessionSectionHeader? = null,
        val mountedAssistant: Assistant? = null,
    ) : SessionListItem {
        override val key: String = session.id
    }
}

// 侧边栏工作区切换选项（"" 代表日常 / 无绑定工作区）。
data class DrawerWorkspaceOption(
    val id: String,
    val name: String,
    val hostPath: String,
    val sessionCount: Int,
    val isDaily: Boolean = false,
)
