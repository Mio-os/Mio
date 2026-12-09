package com.mine.mio.core.workenv

import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.model.Workspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

// WorkspaceRepository 本地实现：IO 线程调度，委托 WorkEnvEngine.workspaceStore 原子持久化。
class WorkspaceRepositoryImpl(private val engineProvider: () -> WorkEnvEngine) : WorkspaceRepository {

    private val engine: WorkEnvEngine by lazy(engineProvider)

    constructor(engine: WorkEnvEngine) : this({ engine })

    override val workspaces: Flow<List<Workspace>> get() = engine.workspaceStore.workspaces

    override suspend fun getById(id: String): Workspace? =
        withContext(Dispatchers.IO) { engine.workspaceStore.getById(id) }

    override suspend fun create(name: String, path: String): Workspace =
        withContext(Dispatchers.IO) { engine.workspaceStore.create(name, path) }

    override suspend fun rename(id: String, name: String) {
        withContext(Dispatchers.IO) { engine.workspaceStore.rename(id, name) }
    }

    override suspend fun updateAvatar(id: String, avatar: String) {
        withContext(Dispatchers.IO) { engine.workspaceStore.updateAvatar(id, avatar) }
    }

    override suspend fun delete(id: String) {
        withContext(Dispatchers.IO) { engine.workspaceStore.delete(id) }
    }
}
