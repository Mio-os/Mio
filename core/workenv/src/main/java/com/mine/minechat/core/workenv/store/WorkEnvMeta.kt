package com.mine.minechat.core.workenv.store

import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvExtension
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// 工作区元数据（envs/<id>/meta.json，文件系统即真相的唯一「库」）。
// 未知字段容忍（旧 meta 的 rootfsId 静默忽略）；容器本体 = 同目录 rootfs/，装没装由 RootfsDoctor 判。
@Serializable
data class WorkEnvMeta(
    val formatVersion: Int = 1,
    val id: String,
    val name: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    // 工作区拓展：全文件访问开关（真实授权另查系统）
    val extGlobal: Boolean = false,
    // 原生 Android shell（危险模式；仅全局、无子集时有效）
    val extNativeShell: Boolean = false,
    // SAF 目录授权 URI（content://...）
    val extTreeUri: String = "",
    // 子集真实路径；空 = 不限定
    val extPath: String = "",
    val projectDirectory: String = "",
) {
    // 领域视图
    val extension: WorkEnvExtension
        get() = WorkEnvExtension(
            global = extGlobal,
            nativeShell = extNativeShell,
            treeUri = extTreeUri,
            path = extPath,
        )
}

// meta.json 读写：损坏 = null 不抛；写 = 临时文件 + 原子替换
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
        projectDirectory = meta.projectDirectory,
    )
}
