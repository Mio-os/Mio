package com.mine.mio.core.workenv

import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvExtension
import com.mine.mio.core.workenv.env.HostDirectoryBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

// WorkEnvRepository 实现：Store 阻塞文件操作统一包 IO 调度器；引擎惰性建（首读写时才触盘）。
class WorkEnvRepositoryImpl(private val engineProvider: () -> WorkEnvEngine) : WorkEnvRepository {

    private val engine: WorkEnvEngine by lazy(engineProvider)

    constructor(engine: WorkEnvEngine) : this({ engine })

    override val workEnvs: Flow<List<WorkEnv>> get() = engine.store.workEnvs

    override suspend fun getById(id: String): WorkEnv? =
        withContext(Dispatchers.IO) { engine.store.getById(id) }

    override suspend fun create(name: String): WorkEnv =
        withContext(Dispatchers.IO) { engine.store.create(name, kind = engine.platformProfile.defaultKind) }

    override suspend fun createHost(name: String, hostPath: String, directAccess: Boolean): WorkEnv =
        withContext(Dispatchers.IO) { engine.store.createHost(name, hostPath, directAccess) }

    override suspend fun rename(id: String, name: String) {
        withContext(Dispatchers.IO) { engine.store.rename(id, name) }
    }

    override suspend fun delete(id: String) {
        withContext(Dispatchers.IO) { engine.store.delete(id) }
    }

    override suspend fun extension(id: String): WorkEnvExtension? =
        withContext(Dispatchers.IO) { engine.store.extensionFor(id) }

    override suspend fun resolveWorkDirectory(id: String, path: String): String? = withContext(Dispatchers.IO) {
        val roots = if (id.isBlank()) engine.defaultNativeRoots() else engine.roots(id)
        roots?.paths?.directory(path)?.first
    }

    override suspend fun browseRoots(workenvId: String): HostDirectoryRoots = withContext(Dispatchers.IO) {
        HostDirectoryBrowser.browseRoots(engine, workenvId)
    }

    override suspend fun listDirectories(
        workenvId: String,
        path: String,
        includeFiles: Boolean,
    ): HostDirectoryListing =
        withContext(Dispatchers.IO) {
            HostDirectoryBrowser.listDirectories(engine, workenvId, path, includeFiles)
        }

    override suspend fun createDirectory(workenvId: String, parentPath: String, name: String): String? =
        withContext(Dispatchers.IO) {
            HostDirectoryBrowser.createDirectory(engine, workenvId, parentPath, name)
        }

    override suspend fun setExtension(id: String, extension: WorkEnvExtension) {
        withContext(Dispatchers.IO) {
            engine.store.setExtension(id, extension)
            // 绑定根变了：旧常驻会话仍绑旧根，全部收掉，下条按新根重建
            engine.shellBackend.shutdown()
        }
    }
}
