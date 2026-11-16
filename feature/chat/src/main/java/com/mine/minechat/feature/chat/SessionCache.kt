package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.TimelineWindow
import com.mine.minechat.core.model.TimelineWindowMode
import com.mine.minechat.core.model.TimelineWindowRequest

// UI 驻留窗口及两侧游标，消息 id 始终沿当前选中分支排列。
internal data class SessionCache(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val hasOlder: Boolean = false,
    val newerCount: Int = 0,
    val keepReadRange: Boolean = hasOlder || newerCount > 0,
) {
    val paged: Boolean get() = hasOlder || newerCount > 0

    fun refreshRequest() = if (!keepReadRange) TimelineWindowRequest() else TimelineWindowRequest(
        anchorId = messages.firstOrNull()?.id,
        mode = TimelineWindowMode.Refresh,
        lastId = messages.lastOrNull()?.id?.takeIf { newerCount > 0 },
    )

    fun withPage(page: TimelineWindow, older: Boolean): SessionCache = if (older) {
        copy(
            messages = page.timeline.messages + messages,
            versions = versions + page.timeline.versions,
            hasOlder = page.hasOlder,
        )
    } else {
        copy(
            messages = messages + page.timeline.messages,
            versions = versions + page.timeline.versions,
            newerCount = page.newerCount,
        )
    }

    companion object {
        fun from(window: TimelineWindow) = SessionCache(
            window.timeline.messages, window.timeline.versions, window.hasOlder, window.newerCount,
        )
    }
}
