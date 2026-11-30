package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatSession
import java.time.LocalDate

// 会话分组头（附着在各分区首条会话上随整行共进退，避免独立 header item 与末条会话同帧删除时 LazyColumn 重锚卡顿）。
sealed interface SessionSectionHeader {
    data object Pinned : SessionSectionHeader
    data class Date(val date: LocalDate) : SessionSectionHeader
}

// 会话列表项模型：以会话为主体，分区头可选附着在分区首行。
sealed interface SessionListItem {
    val key: String

    data class Item(
        val session: ChatSession,
        val header: SessionSectionHeader? = null,
    ) : SessionListItem {
        override val key: String = session.id
    }
}
