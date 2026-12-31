package com.mine.mio.core.container.store

import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerExtension
import com.mine.mio.core.container.env.ContainerAccessMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// 容器元数据（containers/<id>/meta.json，文件系统即真相的唯一「库」）。
// 未知字段容忍；容器本体 = 同目录 rootfs/，装没装由 RootfsDoctor 判。
@Serializable
data class ContainerMeta(
    val formatVersion: Int = 1,
    val id: String,
    val name: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    // 工作区拓展：全文件访问开关（真实授权另查系统）
    val extGlobal: Boolean = false,
    // 原生 Android shell（独立显式开关）
    val extNativeShell: Boolean = false,
    // M10 执行环境形态
    val kind: ContainerAccessMode = ContainerAccessMode.ANDROID_PROOT,
    // 宿主机真实目录路径（HOST_SANDBOX / HOST_DIRECT 消费；空 = 退回本区 files/ 目录）
    val hostPath: String = "",
) {
    // 领域视图
    val extension: ContainerExtension
        get() = ContainerExtension(
            global = extGlobal,
            nativeShell = extNativeShell,
        )
}

// meta.json 读写：损坏 = null 不抛；写 = 临时文件 + 原子替换
object ContainerMetaIo {

    const val META_FILE_NAME = "meta.json"
    const val FILES_DIR_NAME = "files"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    fun read(file: File): ContainerMeta? = try {
        if (!file.isFile) null else json.decodeFromString<ContainerMeta>(file.readText(Charsets.UTF_8))
    } catch (e: Exception) {
        null
    }

    fun writeAtomic(file: File, meta: ContainerMeta) {
        val temp = File(file.parentFile, "${file.name}.tmp-${System.nanoTime()}")
        try {
            temp.writeText(json.encodeToString(ContainerMeta.serializer(), meta), Charsets.UTF_8)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    fun toDomain(meta: ContainerMeta) = Container(
        id = meta.id,
        name = meta.name,
        createdAt = meta.createdAt,
        updatedAt = meta.updatedAt,
    )
}
