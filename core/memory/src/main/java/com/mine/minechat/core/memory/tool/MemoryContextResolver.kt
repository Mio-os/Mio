package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.ChatSelection

/**
 * 记忆工具的会话语境解析（3 级 × 2 栏模型）：主对话 = ChatSelection 动态绑定（当前选中会话）；
 * 沉淀整理 = 构造时显式钉死（后台跑 X 会话不串当前会话，对齐 workenv 按 env 绑定）。
 * 只解析 [sessionId] / [assistantId] 两个语境 id——域分流（scope）的锚点。
 */
internal interface MemoryContextResolver {
    suspend fun sessionId(): String?

    /** 当前助手 id（文件域 assistant scope 的目标；null = 本任务无助手语境）。 */
    suspend fun assistantId(): String?
}

/** 主对话绑定：当前选中会话 + 当前助手。 */
internal class SelectionMemoryContextResolver(
    private val selection: ChatSelection,
) : MemoryContextResolver {
    override suspend fun sessionId(): String? = selection.selectedSessionId.value

    override suspend fun assistantId(): String? =
        selection.currentAssistantId.value.ifBlank { null }
}

/** 会话路整理绑定（钉死会话 + 助手——工具 scope 双域一次到位不串台）。 */
internal class PinnedConversationResolver(
    private val pinnedSessionId: String,
    private val pinnedAssistantId: String,
) : MemoryContextResolver {
    override suspend fun sessionId(): String = pinnedSessionId

    override suspend fun assistantId(): String = pinnedAssistantId
}

/** GLOBAL 整理绑定：会话与助手域都禁用（模型误用得可读拒绝，不崩溃）。 */
internal object NoMemoryContextResolver : MemoryContextResolver {
    override suspend fun sessionId(): String? = null
    override suspend fun assistantId(): String? = null
}

