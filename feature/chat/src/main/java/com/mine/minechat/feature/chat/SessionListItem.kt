package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatSession
import java.time.LocalDate

// 会话列表项模型：置顶分区头 / 日期分区头 / 会话行。
sealed interface SessionListItem {
    // LazyColumn 的 item key（唯一性硬要求）：会话行 = session.id，分区头 = "hdr-" 前缀，两类不会碰撞
    val key: String

    // LazyColumn 的 contentType：分区头与会话行分档，不共用槽位池
    val contentTypeTag: Any

    data class DateHeader(val date: LocalDate) : SessionListItem {
        override val key: String = "hdr-$date"
        override val contentTypeTag: Any = HEADER_TAG
    }

    data object PinnedHeader : SessionListItem {
        override val key: String = "hdr-pinned"
        override val contentTypeTag: Any = HEADER_TAG
    }

    data class Item(val session: ChatSession) : SessionListItem {
        override val key: String = session.id
        override val contentTypeTag: Any = ROW_TAG
    }
}

// contentType 标签（本文件私有，两处引用紧邻 ⇒ 无漂移风险；只作槽位分档的恒等标记，不比内容）
private const val HEADER_TAG = "drawer-header"
private const val ROW_TAG = "drawer-session-row"