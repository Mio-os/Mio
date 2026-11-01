package com.mine.minechat.core.workenv

import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvExtension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * [WorkEnvRepository] 实现：Store 是阻塞文件操作，统一包 IO 调度器。
 *
 * **引擎惰性**（P1-1）：构造依赖改收 `() -> WorkEnvEngine`，引擎在首个真正的读写/枚举时才建——
 * 否则每次聊天页组合创建工具 VM 都会把 `WorkEnvEngine`（mkdirs + 伪装二进制 stat）拉上主线程。
 * 保留直收引擎的次构造给单测/旧装配。
 */
class WorkEnvRepositoryImpl(private val engineProvider: () -> WorkEnvEngine) : WorkEnvRepository {

    private val engine: WorkEnvEngine by lazy(engineProvider)

    constructor(engine: WorkEnvEngine) : this({ engine })

    override val workEnvs: Flow<List<WorkEnv>> get() = engine.store.workEnvs

    override suspend fun getById(id: String): WorkEnv? =
        withContext(Dispatchers.IO) { engine.store.getById(id) }

    override suspend fun create(name: String): WorkEnv =
        withContext(Dispatchers.IO) { engine.store.create(name) }

    override suspend fun rename(id: String, name: String) {
        withContext(Dispatchers.IO) { engine.store.rename(id, name) }
    }

    override suspend fun delete(id: String) {
        withContext(Dispatchers.IO) { engine.store.delete(id) }
    }

    override suspend fun extension(id: String): WorkEnvExtension? =
        withContext(Dispatchers.IO) { engine.store.extensionFor(id) }

    override suspend fun setExtension(id: String, extension: WorkEnvExtension) {
        withContext(Dispatchers.IO) {
            engine.store.setExtension(id, extension)
            // `/workspace` 绑定根变了：旧常驻会话仍绑着旧根，必须全部收掉，下条按新根重建
            engine.shell.shutdown()
        }
    }
}
