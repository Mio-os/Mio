package com.mine.mio.core.domain.tool

import kotlinx.serialization.Serializable
import java.io.OutputStream

// 插件可见的媒体元信息摘要（由 MediaRepository 统一提供，屏蔽内部文件路径与云端凭据）。
@Serializable
data class PluginMediaInfoDto(
    val reference: String,
    val title: String = "",
    val mime: String = "",
    val sizeBytes: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val sha256: String? = null,
    val hasLocal: Boolean = false,
    val hasCloud: Boolean = false,
    val sourceUrl: String? = null,
    val deleted: Boolean = false,
)

// 插件按需导出的裸 Base64 载荷（受单图体积硬上限约束，防止大图撑爆 JS 沙箱）。
@Serializable
data class PluginMediaBase64Dto(
    val reference: String,
    val mime: String = "image/png",
    val base64: String,
    val sizeBytes: Int,
    val sha256: String? = null,
)

// 视频作品摘要（mio-video://v1/{id}）。
@Serializable
data class PluginVideoInfoDto(
    val id: String,
    val reference: String,
    val prompt: String = "",
    val profileName: String = "",
    val phase: String = "",
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long? = null,
    val hasLocal: Boolean = false,
)

@Serializable
data class PluginVideoBase64Dto(
    val reference: String,
    val mime: String = "video/mp4",
    val base64: String,
    val sizeBytes: Int,
)

@Serializable
data class PluginMediaFileDto(
    val reference: String,
    val fileName: String,
    val mime: String,
    val sizeBytes: Long,
    val md5: String,
    val sha1: String,
    val md5First10m: String,
)

// 仅在宿主内传递的媒体读取能力；JS 只能提供媒体记录引用，不能指定文件路径。
interface PluginMediaBody {
    val length: Long
    fun writeTo(destination: OutputStream)
}

// 插件媒体宿主端口（media.read / media.write 权限门控）：对接 MediaRepository 与 VideoGenerationService。
interface PluginMediaApi {
    suspend fun getInfo(reference: String): PluginMediaInfoDto
    suspend fun outboundUrl(reference: String): String?
    suspend fun toBase64(reference: String): PluginMediaBase64Dto
    suspend fun importImage(base64: String, name: String = "plugin.png"): String = error("媒体写入不可用")
    suspend fun deleteImages(references: List<String>): Int = error("媒体写入不可用")
    suspend fun getVideoInfo(reference: String): PluginVideoInfoDto? = null
    suspend fun videoToBase64(reference: String): PluginVideoBase64Dto = error("视频读取不可用")
    suspend fun fileInfo(reference: String): PluginMediaFileDto = error("媒体文件读取不可用")
    suspend fun fileDigest(reference: String, offset: Long, length: Long): String = error("媒体文件读取不可用")
    suspend fun openBody(reference: String, offset: Long, length: Long): PluginMediaBody = error("媒体文件读取不可用")
}
