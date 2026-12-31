package com.mine.mio.core.container.store

import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerExtension
import com.mine.mio.core.container.env.ContainerAccessMode
import com.mine.mio.core.container.filecore.FileOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.UUID

// 容器目录树仓库（filesDir/containers/<id>/{meta.json, rootfs/}，与 Rust ContainerStore 拍平 1:1 对齐）：
// 列表 = 目录扫描（文件系统即真相）；containers 流由变更计数器驱动；
// id 参与路径拼接，validateId 拒绝含分隔符/点号的脏串；meta 损坏 = 不存在，不抛。
class ContainerStore(private val baseDir: File) {

    private val trigger = MutableStateFlow(0)
    internal val changes: Flow<Int> = trigger

    // 全部容器，createdAt 排序（新在下）
    val containers: Flow<List<Container>> =
        trigger.map { scanAll() }.flowOn(Dispatchers.IO)

    fun containersDir(): File = baseDir

    // 容器根（containers/<id>/，存放 meta.json 与独立容器 rootfs/）；id 非法 = null
    fun envDirFor(id: String): File? =
        if (validateId(id)) File(baseDir, id) else null

    // 工具/文件面的根：绑定了真实 hostPath 时直接指向该目录（Android/Linux/Windows 统一），否则落回 containers/<id>/files/
    fun filesDirFor(id: String): File? {
        val envDir = envDirFor(id) ?: return null
        val meta = ContainerMetaIo.read(File(envDir, ContainerMetaIo.META_FILE_NAME)) ?: return null
        if (meta.hostPath.isNotBlank()) {
            return File(meta.hostPath).takeIf { it.isDirectory }
        }
        return File(envDir, ContainerMetaIo.FILES_DIR_NAME)
    }

    fun getById(id: String): Container? =
        envDirFor(id)?.let { ContainerMetaIo.read(File(it, ContainerMetaIo.META_FILE_NAME)) }
            ?.let(ContainerMetaIo::toDomain)

    // 读工作区 meta 原件。工作区不存在 = null
    fun metaFor(id: String): ContainerMeta? =
        envDirFor(id)?.let { ContainerMetaIo.read(File(it, ContainerMetaIo.META_FILE_NAME)) }

    // 读工作区拓展配置；工作区不存在 = null
    fun extensionFor(id: String): ContainerExtension? = metaFor(id)?.extension

    // 写工作区拓展配置（meta 不存在 = 静默忽略）
    @Synchronized
    fun setExtension(id: String, extension: ContainerExtension) {
        val envDir = envDirFor(id) ?: return
        val metaFile = File(envDir, ContainerMetaIo.META_FILE_NAME)
        val meta = ContainerMetaIo.read(metaFile) ?: return
        ContainerMetaIo.writeAtomic(
            metaFile,
            meta.copy(
                extGlobal = extension.global,
                extNativeShell = extension.nativeShell,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        bump()
    }

    @Synchronized
    fun create(
        name: String,
        kind: ContainerAccessMode = ContainerAccessMode.ANDROID_PROOT,
        hostPath: String = "",
    ): Container {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val envDir = File(baseDir, id)
        File(envDir, ContainerMetaIo.FILES_DIR_NAME).mkdirs()
        val cleanHostPath = hostPath.trim()
        val meta = ContainerMeta(
            id = id,
            name = name,
            createdAt = now,
            updatedAt = now,
            extGlobal = true,
            extNativeShell = true,
            kind = kind,
            hostPath = cleanHostPath,
        )
        ContainerMetaIo.writeAtomic(File(envDir, ContainerMetaIo.META_FILE_NAME), meta)
        bump()
        return ContainerMetaIo.toDomain(meta)
    }

    // 新建宿主机工作区：校验目录存在并规范化路径；删除时仅删 containers/<id>/ 元数据，绝不删宿主机真实目录
    @Synchronized
    fun createHost(name: String, hostPath: String, directAccess: Boolean = false): Container {
        val target = File(hostPath.trim()).canonicalFile
        require(target.isDirectory && target.canRead()) { "宿主机目录不存在或不可读: $hostPath" }
        val kind = if (directAccess) ContainerAccessMode.HOST_DIRECT else ContainerAccessMode.HOST_SANDBOX
        return create(name = name, kind = kind, hostPath = target.path)
    }

    @Synchronized
    fun rename(id: String, name: String) {
        val envDir = envDirFor(id) ?: return
        val metaFile = File(envDir, ContainerMetaIo.META_FILE_NAME)
        val meta = ContainerMetaIo.read(metaFile) ?: return
        ContainerMetaIo.writeAtomic(metaFile, meta.copy(name = name, updatedAt = System.currentTimeMillis()))
        bump()
    }

    // 递归删 containers/<id>/ 整目录（含该区容器 rootfs，同生共死）；不回清助手绑定列（软引用）
    @Synchronized
    fun delete(id: String) {
        val envDir = envDirFor(id) ?: return
        FileOps.deleteTreeNoFollow(envDir)
        bump()
    }

    internal fun listAll(): List<Container> = scanAll()

    private fun scanAll(): List<Container> {
        val dirs = baseDir.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            ContainerMetaIo.read(File(dir, ContainerMetaIo.META_FILE_NAME))?.let(ContainerMetaIo::toDomain)
        // 创建顺序：旧在上、新建排下面
        }.sortedBy { it.createdAt }
    }

    private fun validateId(id: String): Boolean =
        id.isNotEmpty() && id != "." && id != ".." &&
            !id.contains('/') && !id.contains('\\') && !id.contains('\u0000')

    @Synchronized
    private fun bump() {
        trigger.value++
    }
}
