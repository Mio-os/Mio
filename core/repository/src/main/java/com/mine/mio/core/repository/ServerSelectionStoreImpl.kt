package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.ServerSettingDao
import com.mine.mio.core.database.entity.ServerSettingEntity
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.model.StartupSnapshot
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

// 服务端节点选中指针仓库（落盘 mio.db server_setting，namespace = selection，供无头 Server 独立运行，零 DataStore 依赖）。
class ServerSelectionStoreImpl(
    private val dao: ServerSettingDao,
) : SelectionStore {

    private val cached = AtomicReference(StartupSnapshot())

    override val modelId: Flow<String> = dao.observeValue(NAMESPACE, KEY_MODEL_ID)
        .map { it.orEmpty() }
        .onEach { v -> cached.updateAndGet { it.copy(modelId = v) } }

    override val assistantId: Flow<String> = dao.observeValue(NAMESPACE, KEY_ASSISTANT_ID)
        .map { it.orEmpty() }
        .onEach { v -> cached.updateAndGet { it.copy(assistantId = v) } }

    override val sessionId: Flow<String> = dao.observeValue(NAMESPACE, KEY_SESSION_ID)
        .map { it.orEmpty() }
        .onEach { v -> cached.updateAndGet { it.copy(sessionId = v) } }

    override suspend fun setModelId(id: String) {
        dao.upsert(ServerSettingEntity(NAMESPACE, KEY_MODEL_ID, id, System.currentTimeMillis()))
        cached.updateAndGet { it.copy(modelId = id) }
    }

    override suspend fun setAssistantId(id: String) {
        dao.upsert(ServerSettingEntity(NAMESPACE, KEY_ASSISTANT_ID, id, System.currentTimeMillis()))
        cached.updateAndGet { it.copy(assistantId = id) }
    }

    override suspend fun setSessionId(id: String) {
        dao.upsert(ServerSettingEntity(NAMESPACE, KEY_SESSION_ID, id, System.currentTimeMillis()))
        cached.updateAndGet { it.copy(sessionId = id) }
    }

    override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
        val now = System.currentTimeMillis()
        dao.upsert(ServerSettingEntity(NAMESPACE, KEY_ASSISTANT_ID, assistantId, now))
        dao.upsert(ServerSettingEntity(NAMESPACE, KEY_SESSION_ID, sessionId, now))
        cached.updateAndGet { it.copy(assistantId = assistantId, sessionId = sessionId) }
    }

    override fun startupSnapshot(): StartupSnapshot = cached.get()

    override fun syncStartupMirror(snapshot: StartupSnapshot) {
        cached.set(snapshot)
    }

    companion object {
        const val NAMESPACE = "selection"
        private const val KEY_MODEL_ID = "model_id"
        private const val KEY_ASSISTANT_ID = "assistant_id"
        private const val KEY_SESSION_ID = "session_id"
    }
}
