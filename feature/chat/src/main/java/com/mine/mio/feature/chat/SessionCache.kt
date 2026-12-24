package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowMode
import com.mine.mio.core.model.TimelineWindowRequest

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
            keepReadRange = true,
        )
    } else {
        copy(
            messages = messages + page.timeline.messages,
            versions = versions + page.timeline.versions,
            newerCount = page.newerCount,
            keepReadRange = true,
        )
    }

    // 终结原位升格（对齐 Responses API response.completed）：纯内存替换或追加权威消息并同步同槽版本，零 HTTP 重拉。
    fun withCommittedMessage(
        message: ChatMessage,
        slotVersions: List<String>?,
        replacedId: String? = null,
    ): SessionCache {
        val nextMessages = when {
            messages.any { it.id == message.id } -> messages.map { if (it.id == message.id) message else it }
            replacedId != null && messages.any { it.id == replacedId } ->
                messages.map { if (it.id == replacedId) message else it }
            else -> messages + message
        }
        val nextVersions = when {
            message.role == ChatRole.User -> nextMessages.associate { it.id to listOf(it.id) }
            slotVersions.isNullOrEmpty() -> versions
            else -> {
                val clean = slotVersions.distinct()
                versions.toMutableMap().apply {
                    for (vid in clean) put(vid, clean)
                    put(message.id, clean)
                }
            }
        }
        return copy(messages = nextMessages, versions = nextVersions)
    }

    companion object {
        fun from(
            window: TimelineWindow,
            preserveReadRange: Boolean = false,
        ) = SessionCache(
            messages = window.timeline.messages,
            versions = window.timeline.versions,
            hasOlder = window.hasOlder,
            newerCount = window.newerCount,
            keepReadRange = preserveReadRange || window.hasOlder || window.newerCount > 0,
        )
    }
}
