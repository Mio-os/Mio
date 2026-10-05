package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatSession
import java.time.LocalDate

/** 侧边栏会话列表项：置顶分区头 / 日期分区头 / 会话行（对齐 MR 的 ConversationListItem）。 */
sealed interface SessionListItem {
    /**
     * LazyColumn 的 item key（**唯一性是硬要求**：重复 key 直接崩溃）。
     * 收口到模型而非散在渲染处 ⇒ 唯一性成为可核证的属性：会话行 = `session.id`（实测形如 `s{millis}_{seq}`），
     * 分区头 = `hdr-…` 前缀，两类**不可能碰撞**（会话 id 恒为 `s` 前缀 + 数字）。
     */
    val key: String

    /**
     * LazyColumn 的 contentType：按「渲染形态」分档，让分区头与会话行**不共用槽位池**。
     * （与消息列表不同：那边全是同一个 MessageBubble，分档反而缩小复用池；这边头与行确属两种形态。）
     */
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