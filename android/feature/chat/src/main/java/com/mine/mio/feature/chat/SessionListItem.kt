package com.mine.mio.feature.chat

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import java.time.LocalDate

// 会话分组头（独立稳定 key 列表项，删除首条会话时分区头保持原地不动、零闪烁）。
sealed interface SessionSectionHeader {
    data object Pinned : SessionSectionHeader
    data class Date(val date: LocalDate) : SessionSectionHeader
}

// 抽屉列表项模型：独立分区头 + 当前工作区内的会话行。
sealed interface SessionListItem {
    val key: String

    data class Header(
        val header: SessionSectionHeader,
    ) : SessionListItem {
        override val key: String = when (header) {
            SessionSectionHeader.Pinned -> "header:pinned"
            is SessionSectionHeader.Date -> "header:date:${header.date}"
        }
    }

    data class Item(
        val session: ChatSession,
        val mountedAssistant: Assistant? = null,
    ) : SessionListItem {
        override val key: String = session.id
    }
}

// 侧边栏工作区切换选项（纯真实工作区：id + 名称 + 真实目录路径 + 可选头像）。
data class DrawerWorkspaceOption(
    val id: String,
    val name: String,
    val path: String,
    val avatar: String = "",
)
