package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * rootfs 镜像元数据（`workenv/rootfs/<imageId>/meta.json`，M2方案 §3.2 + M3 verified）。
 * 与镜像树同目录 ⇒ 目录 rename 换位即「树+meta」一次性原子提交；
 * 体例照 [com.mine.minechat.core.workenv.store.WorkEnvMeta]（ignoreUnknownKeys、损坏=null、原子写）。
 * [verified] = 安装时 sha256 硬验过：M2 存量 meta 无字段读 true（当时恒硬验）；M3 自定义未填 sha256 = false。
 */
@Serializable
data class RootfsMeta(
    val formatVersion: Int = 1,
    val imageId: String,
    val version: String,
    val abi: String,
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val installedAt: Long = 0L,
    /** 实际下载成功的源（failover 落点，排查用）。 */
    val sourceUrl: String = "",
    val verified: Boolean = true,
)

/** meta.json 读写：损坏 = null 不抛（Doctor 据此判 Broken）；写 = 临时文件 + 原子替换。 */
object RootfsMetaIo {

    const val META_FILE_NAME = "meta.json"
    const val ROOT_DIR_NAME = "root"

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

    /** meta → domain 投影（displayName 归登记条目，meta 不冗余存）。 */
    fun toImageInfo(meta: RootfsMeta, spec: RootfsImageSpec) = RootfsImageInfo(
        imageId = meta.imageId,
        displayName = spec.displayName,
        version = meta.version,
        abi = meta.abi,
        sha256 = meta.sha256,
        sizeBytes = meta.sizeBytes,
        installedAt = meta.installedAt,
        verified = meta.verified,
    )
}
