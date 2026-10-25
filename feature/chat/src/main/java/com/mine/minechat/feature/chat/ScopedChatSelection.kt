package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * 会话作用域页（子代理）的选中态存储：只活在当前页面内存里，**不落盘**、不碰全局
 * `ChatSelection`。页面用 [ChatSelection] 的同一套语义（模型/助手/会话三指针），
 * 但写只回灌本页内存，退出页面即丢弃。
 */
internal class ScopedSelectionStore(initial: StartupSnapshot) : SelectionStore {

    private val state = MutableStateFlow(initial)

    override val modelId = state.map { it.modelId }.distinctUntilChanged()
    override val assistantId = state.map { it.assistantId }.distinctUntilChanged()
    override val sessionId = state.map { it.sessionId }.distinctUntilChanged()

    override suspend fun setModelId(id: String) {
        state.value = state.value.copy(modelId = id)
    }

    override suspend fun setAssistantId(id: String) {
        state.value = state.value.copy(assistantId = id)
    }

    override suspend fun setSessionId(id: String) {
        state.value = state.value.copy(sessionId = id)
    }

    override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
        state.value = state.value.copy(assistantId = assistantId, sessionId = sessionId)
    }

    override fun startupSnapshot(): StartupSnapshot = state.value

    override fun syncStartupMirror(snapshot: StartupSnapshot) {
        state.value = snapshot
    }
}