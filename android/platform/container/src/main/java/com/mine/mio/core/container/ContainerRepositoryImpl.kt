package com.mine.mio.core.container

import com.mine.mio.core.container.env.HostDirectoryBrowser
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.domain.repository.HostFsRepository
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerExtension
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

// ContainerRepository 实现：Store 阻塞文件操作统一包 IO 调度器；引擎惰性建（首读写时才触盘）。
class ContainerRepositoryImpl(private val engineProvider: () -> ContainerEngine) : ContainerRepository {

    private val engine: ContainerEngine by lazy(engineProvider)

    constructor(engine: ContainerEngine) : this({ engine })

    override val containers: Flow<List<Container>> get() = engine.store.containers

    override suspend fun getById(id: String): Container? =
        withContext(Dispatchers.IO) { engine.store.getById(id) }

    override suspend fun create(name: String): Container =
        withContext(Dispatchers.IO) { engine.store.create(name, kind = engine.platformProfile.defaultKind) }

    override suspend fun rename(id: String, name: String) {
        withContext(Dispatchers.IO) { engine.store.rename(id, name) }
    }

    override suspend fun delete(id: String) {
        withContext(Dispatchers.IO) { engine.store.delete(id) }
    }

    override suspend fun extension(id: String): ContainerExtension? =
        withContext(Dispatchers.IO) { engine.store.extensionFor(id) }

    override suspend fun resolveContainerDirectory(id: String, path: String): String? = withContext(Dispatchers.IO) {
        val roots = if (id.isBlank()) engine.defaultNativeRoots() else engine.roots(id)
        roots?.paths?.directory(path)?.first
    }

    override suspend fun setExtension(id: String, extension: ContainerExtension) {
        withContext(Dispatchers.IO) {
            engine.store.setExtension(id, extension)
            // 绑定根变了：旧常驻会话仍绑旧根，全部收掉，下条按新根重建
            engine.shellBackend.shutdown()
        }
    }
}

// HostFsRepository 实现：与容器管理解耦的宿主机目录浏览仓库。
class HostFsRepositoryImpl(private val engineProvider: () -> ContainerEngine) : HostFsRepository {

    private val engine: ContainerEngine by lazy(engineProvider)

    constructor(engine: ContainerEngine) : this({ engine })

    override suspend fun browseRoots(workspaceId: String): HostDirectoryRoots = withContext(Dispatchers.IO) {
        HostDirectoryBrowser.browseRoots(engine, workspaceId)
    }

    override suspend fun listDirectories(
        workspaceId: String,
        path: String,
        includeFiles: Boolean,
    ): HostDirectoryListing =
        withContext(Dispatchers.IO) {
            HostDirectoryBrowser.listDirectories(engine, workspaceId, path, includeFiles)
        }

    override suspend fun createDirectory(workspaceId: String, parentPath: String, name: String): String? =
        withContext(Dispatchers.IO) {
            HostDirectoryBrowser.createDirectory(engine, workspaceId, parentPath, name)
        }

    override suspend fun resolveDefaultDirectory(path: String): String? = withContext(Dispatchers.IO) {
        engine.defaultNativeRoots().paths.directory(path)?.first
    }
}
