package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.SelectionDataStore
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow

/**
 * 「当前选中」持久化实现：委托 [SelectionDataStore]（DataStore 权威源 + SP 启动镜像，
 * 镜像语义见 SelectionDataStore / StartupMirror KDoc）。
 */
class SelectionStoreImpl(private val store: SelectionDataStore) : SelectionStore {
    override val modelId: Flow<String> = store.modelId
    override val assistantId: Flow<String> = store.assistantId
    override val sessionId: Flow<String> = store.sessionId

    override suspend fun setModelId(id: String) = store.setModelId(id)
    override suspend fun setAssistantId(id: String) = store.setAssistantId(id)
    override suspend fun setSessionId(id: String) = store.setSessionId(id)
    override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) =
        store.setAssistantAndSession(assistantId, sessionId)

    override fun startupSnapshot(): StartupSnapshot = store.startupSnapshot()
    override fun syncStartupMirror(snapshot: StartupSnapshot) = store.syncStartupMirror(snapshot)
}