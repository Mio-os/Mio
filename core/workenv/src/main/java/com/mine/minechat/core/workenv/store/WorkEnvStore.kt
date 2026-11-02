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

/**
 * 工作区目录树仓库（`filesDir/workenv/envs/<id>/{meta.json, files/}`，方案 D4/D8/D9）：
 * - 列表 = **目录扫描**（文件系统即真相，无 Room/无缓存失效问题）；[workEnvs] 流由内部
 *   变更计数器驱动（create/rename/delete 后 bump），首 collect 即扫一次；
 * - id = [UUID]；id 参与路径拼接 ⇒ [validateId] 拒绝一切含分隔符/点号的值
 *   （**绑定列可能残留任意脏串**，这是路径注入的正面防线）；
 * - meta 损坏的工作区在列表与 getById 里都 = 不存在（跳过/null），不抛。
 *
 * 并发口径：单进程 + 变更操作 [synchronized]；文件面的读写并发安全由 FileOps 原子写兜底。
 */
class WorkEnvStore(private val baseDir: File) {

    private val trigger = MutableStateFlow(0)

    /** 全部工作区，createdAt 倒排（新在上）。 */
    val workEnvs: Flow<List<WorkEnv>> =
        trigger.map { scanAll() }.flowOn(Dispatchers.IO)

    fun envsDir(): File = File(baseDir, "envs")

    /** 工作区根（`envs/<id>/`）；id 非法 = null。 */
    fun envDirFor(id: String): File? =
        if (validateId(id)) File(envsDir(), id) else null

    /** 工具/文件面的根（`envs/<id>/files/`）；工作区不存在 = null（**不建目录**，存在性即真相）。 */
    fun filesDirFor(id: String): File? =
        envDirFor(id)?.let { File(it, WorkEnvMetaIo.FILES_DIR_NAME) }?.takeIf { dir ->
            File(dir.parentFile, WorkEnvMetaIo.META_FILE_NAME).isFile
        }

    fun getById(id: String): WorkEnv? =
        envDirFor(id)?.let { WorkEnvMetaIo.read(File(it, WorkEnvMetaIo.META_FILE_NAME)) }
            ?.let(WorkEnvMetaIo::toDomain)

    /** 读工作区 meta 原件。工作区不存在 = null。 */
    fun metaFor(id: String): WorkEnvMeta? =
        envDirFor(id)?.let { WorkEnvMetaIo.read(File(it, WorkEnvMetaIo.META_FILE_NAME)) }

    /** 读工作区拓展配置；工作区不存在 = null。 */
    fun extensionFor(id: String): WorkEnvExtension? = metaFor(id)?.extension

    /** 写工作区拓展配置（只动四个 ext 字段；meta 不存在 = 静默忽略）。 */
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

    /** 递归删 `envs/<id>/` 整目录（**含该区容器 rootfs**，M4 同生共死）；不回清任何助手的绑定列（软引用口径，方案 D2）。 */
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
        // 创建顺序（旧在上、新建排下面——用户裁定 2026-11-02，替换原“新的置顶”降序）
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
