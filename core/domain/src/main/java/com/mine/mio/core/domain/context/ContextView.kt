package com.mine.mio.core.domain.context

import kotlinx.serialization.Serializable

// 无损上下文视图中的一段区间折叠标记：仅改变喂给模型的投影，Room 原始消息树一字不删。
@Serializable
data class ContextCollapseSpan(
    val id: String,
    val fromMessageId: String,
    val toMessageId: String,
    val summary: String,
)

// 单会话无损上下文遮罩状态（零 Room schema 变更，落盘于 filesDir/context-views/<sessionId>.json）。
@Serializable
data class ContextViewState(
    val hiddenIds: Set<String> = emptySet(),
    val collapsedSpans: List<ContextCollapseSpan> = emptyList(),
    val pinnedIds: Set<String> = emptySet(),
    val revision: Long = 0L,
) {
    val isEmpty: Boolean
        get() = hiddenIds.isEmpty() && collapsedSpans.isEmpty() && pinnedIds.isEmpty()

    companion object {
        val EMPTY = ContextViewState()
    }
}

// 会话无损上下文视图存储口（纯 JVM，由 core:session 提供文件级实现）。
interface ContextViewStore {
    suspend fun get(sessionId: String): ContextViewState
    suspend fun update(sessionId: String, transform: (ContextViewState) -> ContextViewState): ContextViewState
    suspend fun clear(sessionId: String)
}
