package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 容器元数据（`envs/<envId>/rootfs.meta.json`，M4 · 容器归工作区）——与 `rootfs/` **同级**，
 * 与镜像树同目录 ⇒ 目录 rename 换位即「树+meta」一次性原子提交；
 * 体例照 [com.mine.minechat.core.workenv.store.WorkEnvMeta]（ignoreUnknownKeys、损坏=null、原子写）。
 * [displayName] 随 meta 落盘（M4：全局登记表退役后，展示名只有这一处来源）。
 * [verified] 2026-10-29 起恒 false（一律不校验 sha256），保留字段供 meta 向后兼容。
 */
@Serializable
data class RootfsMeta(
    val formatVersion: Int = 1,
    val imageId: String,
    val displayName: String = "",
    val version: String,
    val abi: String,
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val installedAt: Long = 0L,
    /** 实际下载成功的源（failover 落点，排查用）。 */
    val sourceUrl: String = "",
    val verified: Boolean = false,
)

/** meta.json 读写：损坏 = null 不抛（Doctor 据此判 Broken）；写 = 临时文件 + 原子替换。 */
object RootfsMetaIo {

    const val META_FILE_NAME = "rootfs.meta.json"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    fun read(file: File): RootfsMeta? = try {
        if (!file.isFile) null else json.decodeFromString<RootfsMeta>(file.readText(Charsets.UTF_8))
    } catch (e: Exception) {
        null
    }

    fun writeAtomic(file: File, meta: RootfsMeta) {
        val temp = File(file.parentFile, "${file.name}.tmp-${System.nanoTime()}")
        try {
            file.parentFile?.mkdirs()
            temp.writeText(json.encodeToString(RootfsMeta.serializer(), meta), Charsets.UTF_8)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    /** meta → domain 投影（displayName 自 M4 起随 meta 落盘）。 */
    fun toImageInfo(meta: RootfsMeta) = RootfsImageInfo(
        imageId = meta.imageId,
        displayName = meta.displayName.ifBlank { meta.imageId },
        version = meta.version,
        abi = meta.abi,
        sha256 = meta.sha256,
        sizeBytes = meta.sizeBytes,
        installedAt = meta.installedAt,
        verified = meta.verified,
    )
}
