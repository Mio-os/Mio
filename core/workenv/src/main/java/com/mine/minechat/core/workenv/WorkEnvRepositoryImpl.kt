package com.mine.minechat.core.workenv

import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.WorkEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** [WorkEnvRepository] 实现：Store 是阻塞文件操作，统一包 IO 调度器。 */
class WorkEnvRepositoryImpl(private val engine: WorkEnvEngine) : WorkEnvRepository {

    override val workEnvs: Flow<List<WorkEnv>> = engine.store.workEnvs

    override suspend fun getById(id: String): WorkEnv? =
        withContext(Dispatchers.IO) { engine.store.getById(id) }

    override suspend fun create(name: String): WorkEnv =
        withContext(Dispatchers.IO) { engine.store.create(name) }

    override suspend fun rename(id: String, name: String) {
        withContext(Dispatchers.IO) { engine.store.rename(id, name) }
    }

    override suspend fun setRootfsId(id: String, rootfsId: String) {
        withContext(Dispatchers.IO) { engine.store.setRootfsId(id, rootfsId) }
    }

    override suspend fun getRootfsId(id: String): String? =
        withContext(Dispatchers.IO) { engine.store.metaFor(id)?.rootfsId }

    override suspend fun delete(id: String) {
        withContext(Dispatchers.IO) { engine.store.delete(id) }
    }
}
