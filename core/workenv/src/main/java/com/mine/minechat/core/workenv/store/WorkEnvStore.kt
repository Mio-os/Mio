package com.mine.minechat.core.workenv.store

import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvExtension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.UUID

// 工作区目录树仓库（filesDir/workenv/envs/<id>/{meta.json, files/}）：
// 列表 = 目录扫描（文件系统即真相）；workEnvs 流由变更计数器驱动；
// id 参与路径拼接，validateId 拒绝含分隔符/点号的脏串；meta 损坏 = 不存在，不抛。
class WorkEnvStore(private val baseDir: File) {

    private val trigger = MutableStateFlow(0)
    internal val changes: Flow<Int> = trigger

    // 全部工作区，createdAt 排序（新在下）
    val workEnvs: Flow<List<WorkEnv>> =
        trigger.map { scanAll() }.flowOn(Dispatchers.IO)

    fun envsDir(): File = File(baseDir, "envs")

    // 工作区根（envs/<id>/）；id 非法 = null
    fun envDirFor(id: String): File? =
        if (validateId(id)) File(envsDir(), id) else null

    // 工具/文件面的根（envs/<id>/files/）；工作区不存在 = null（不建目录，存在性即真相）
    fun filesDirFor(id: String): File? =
        envDirFor(id)?.let { File(it, WorkEnvMetaIo.FILES_DIR_NAME) }?.takeIf { dir ->
            File(dir.parentFile, WorkEnvMetaIo.META_FILE_NAME).isFile
        }

    fun getById(id: String): WorkEnv? =
        envDirFor(id)?.let { WorkEnvMetaIo.read(File(it, WorkEnvMetaIo.META_FILE_NAME)) }
            ?.let(WorkEnvMetaIo::toDomain)

    // 读工作区 meta 原件。工作区不存在 = null
    fun metaFor(id: String): WorkEnvMeta? =
        envDirFor(id)?.let { WorkEnvMetaIo.read(File(it, WorkEnvMetaIo.META_FILE_NAME)) }

    // 读工作区拓展配置；工作区不存在 = null
    fun extensionFor(id: String): WorkEnvExtension? = metaFor(id)?.extension

    @Synchronized
    fun setProjectDirectory(id: String, path: String): Boolean {
        val directory = envDirFor(id) ?: return false
        val file = directory.resolve(WorkEnvMetaIo.META_FILE_NAME)
        val meta = WorkEnvMetaIo.read(file) ?: return false
        WorkEnvMetaIo.writeAtomic(file, meta.copy(projectDirectory = path, updatedAt = System.currentTimeMillis()))
        bump()
        return true
    }

    // 写工作区拓展配置（只动四个 ext 字段；meta 不存在 = 静默忽略）
    @Synchronized
    fun setExtension(id: String, extension: WorkEnvExtension) {
        val envDir = envDirFor(id) ?: return
        val metaFile = File(envDir, WorkEnvMetaIo.META_FILE_NAME)
        val meta = WorkEnvMetaIo.read(metaFile) ?: return
        WorkEnvMetaIo.writeAtomic(
            metaFile,
            meta.copy(
                extGlobal = extension.global,
                extNativeShell = extension.nativeShell,
                extTreeUri = extension.treeUri,
                extPath = extension.path,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        bump()
    }

    @Synchronized
    fun create(name: String): WorkEnv {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val envDir = File(envsDir(), id)
        File(envDir, WorkEnvMetaIo.FILES_DIR_NAME).mkdirs()
        WorkEnvMetaIo.writeAtomic(
            File(envDir, WorkEnvMetaIo.META_FILE_NAME),
            WorkEnvMeta(id = id, name = name, createdAt = now, updatedAt = now),
        )
        bump()
        return WorkEnv(id = id, name = name, createdAt = now, updatedAt = now)
    }

    @Synchronized
    fun rename(id: String, name: String) {
        val envDir = envDirFor(id) ?: return
        val metaFile = File(envDir, WorkEnvMetaIo.META_FILE_NAME)
        val meta = WorkEnvMetaIo.read(metaFile) ?: return
        WorkEnvMetaIo.writeAtomic(metaFile, meta.copy(name = name, updatedAt = System.currentTimeMillis()))
        bump()
    }

    // 递归删 envs/<id>/ 整目录（含该区容器 rootfs，同生共死）；不回清助手绑定列（软引用）
    @Synchronized
    fun delete(id: String) {
        val envDir = envDirFor(id) ?: return
        envDir.deleteRecursively()
        bump()
    }

    private fun scanAll(): List<WorkEnv> {
        val dirs = envsDir().listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            WorkEnvMetaIo.read(File(dir, WorkEnvMetaIo.META_FILE_NAME))?.let(WorkEnvMetaIo::toDomain)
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
