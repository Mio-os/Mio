package com.mine.minechat.core.workenv.store

import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvExtension
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 工作区元数据（`envs/<id>/meta.json`，文件系统即真相的唯一「库」，方案 D4）。
 * 未知字段容忍（ignoreUnknownKeys）——将来加字段旧版 APK 也能读。
 *
 * **M4（2026-10-29 用户裁定）**：容器归工作区——不再有 `rootfsId` 绑定字段（M3 的
 * `rootfsId` 已删；旧 meta 里的该键被 ignoreUnknownKeys 静默忽略）。
 * 容器本体 = 同目录下的 `rootfs/`，装没装由 [com.mine.minechat.core.workenv.linuxenv.RootfsDoctor] 判。
 */
@Serializable
data class WorkEnvMeta(
    val formatVersion: Int = 1,
    val id: String,
    val name: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    /** M6 工作区拓展：全文件访问开关（真实授权另查系统）。 */
    val extGlobal: Boolean = false,
    /** M6：原生 Android shell（危险模式；仅全局、无子集时有效）。 */
    val extNativeShell: Boolean = false,
    /** M6：SAF 目录授权 URI（`content://...`）。 */
    val extTreeUri: String = "",
    /** M6：子集真实路径；空 = 不限定。 */
    val extPath: String = "",
) {
    /** 领域视图。 */
    val extension: WorkEnvExtension
        get() = WorkEnvExtension(
            global = extGlobal,
            nativeShell = extNativeShell,
            treeUri = extTreeUri,
            path = extPath,
        )
}

/** meta.json 读写：损坏 = null 不抛（列表跳过、详情报「已损坏」）；写 = 临时文件 + 原子替换。 */
object WorkEnvMetaIo {

    const val META_FILE_NAME = "meta.json"
    const val FILES_DIR_NAME = "files"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    fun read(file: File): WorkEnvMeta? = try {
        if (!file.isFile) null else json.decodeFromString<WorkEnvMeta>(file.readText(Charsets.UTF_8))
    } catch (e: Exception) {
        null
    }

    fun writeAtomic(file: File, meta: WorkEnvMeta) {
        val temp = File(file.parentFile, "${file.name}.tmp-${System.nanoTime()}")
        try {
            temp.writeText(json.encodeToString(WorkEnvMeta.serializer(), meta), Charsets.UTF_8)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    fun toDomain(meta: WorkEnvMeta) = WorkEnv(
        id = meta.id,
        name = meta.name,
        createdAt = meta.createdAt,
        updatedAt = meta.updatedAt,
    )
}
