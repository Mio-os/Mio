package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.RunSource

// 记忆工具的会话语境解析（2026-11-09 派发统一）：语境从**调用身份**解析——谁在调这轮生成就解析谁的会话，
// 不再吃全局选中（根治后台子代理跑记忆工具串台到 UI 当前会话）。
// 只解析 sessionId / assistantId 两个语境 id（域分流的锚点）。
internal interface MemoryContextResolver {
    suspend fun sessionId(): String?

    // 当前助手 id（assistant scope 的目标；null = 无助手语境）。
    suspend fun assistantId(): String?
}

// 按调用身份解析：主聊天/子代理 = 调用会话自身（行不存在 = 无会话语境）；
// 记忆沉淀（RunSource.MEMORY）= 溯源到父会话（会话域 = 源会话、角色域 = 源会话的助手；
// 全局沉淀无父级 ⇒ 两域全关，只写 GLOBAL）。
internal class CallMemoryContextResolver(
    private val sessions: SessionRepository,
    private val call: ToolCallContext,
) : MemoryContextResolver {

    // 调用会话行（懒读一次，两个语境共用；行不存在 = 无会话语境）
    private var sessionRow: ChatSession? = null
    private var resolved = false

    private suspend fun sessionRow(): ChatSession? {
        if (!resolved) {
            resolved = true
            sessionRow = call.sessionId.takeIf { it.isNotBlank() }?.let { sessions.getById(it) }
        }
        return sessionRow
    }

    override suspend fun sessionId(): String? = when (call.runSource) {
        RunSource.MEMORY -> call.rootSessionId?.takeIf { it.isNotBlank() }
        else -> sessionRow()?.id
    }

    override suspend fun assistantId(): String? = when (call.runSource) {
        // 沉淀路：角色域 = 源会话的助手（MEMORY 会话自身的 assistantId 即源助手，双保险取父行）
        RunSource.MEMORY -> sessionId()?.let { sessions.getById(it)?.assistantId }
        else -> sessionRow()?.assistantId
    }
}
