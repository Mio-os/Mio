package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.ChatSelection

// 记忆工具的会话语境解析：主对话 = ChatSelection 动态绑定；沉淀整理 = 构造时显式钉死。
// 只解析 sessionId / assistantId 两个语境 id（域分流的锚点）。
internal interface MemoryContextResolver {
    suspend fun sessionId(): String?

    // 当前助手 id（assistant scope 的目标；null = 无助手语境）。
    suspend fun assistantId(): String?
}

// 主对话绑定：当前选中会话 + 当前助手。
internal class SelectionMemoryContextResolver(
    private val selection: ChatSelection,
) : MemoryContextResolver {
    override suspend fun sessionId(): String? = selection.selectedSessionId.value

    override suspend fun assistantId(): String? =
        selection.currentAssistantId.value.ifBlank { null }
}

// 会话路整理绑定（钉死会话 + 助手，不串台）。
internal class PinnedConversationResolver(
    private val pinnedSessionId: String,
    private val pinnedAssistantId: String,
) : MemoryContextResolver {
    override suspend fun sessionId(): String = pinnedSessionId

    override suspend fun assistantId(): String = pinnedAssistantId
}

// GLOBAL 整理绑定：会话与助手域都禁用（误用得可读拒绝，不崩溃）。
internal object NoMemoryContextResolver : MemoryContextResolver {
    override suspend fun sessionId(): String? = null
    override suspend fun assistantId(): String? = null
}

