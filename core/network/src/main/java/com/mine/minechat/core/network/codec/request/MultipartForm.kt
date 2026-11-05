package com.mine.minechat.core.network.codec.request

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

// multipart/form-data 请求体构造（codec 层·请求侧，ASR 等文件上传用；文件名必须带扩展名）
internal object MultipartForm {

    // 一个 multipart 分片：文本字段（fileBytes 为 null）或文件字段（非 null）
    data class Part(
        val name: String,
        val value: String = "",
        // 非 null = 文件分片
        val fileBytes: ByteArray? = null,
        // 文件名必须带扩展名（服务端据此判格式）；文本分片忽略此字段
        val fileName: String = "",
        // 文件 MIME；空则按扩展名猜
        val contentType: String = "",
    ) {
        // 含 ByteArray 的 data class：手写 equals/hashCode，避免单测里「同样内容应相等」假红
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Part) return false
            if (name != other.name || value != other.value || fileName != other.fileName) return false
            if (contentType != other.contentType) return false
            return when {
                fileBytes == null && other.fileBytes == null -> true
                fileBytes == null || other.fileBytes == null -> false
                else -> fileBytes.contentEquals(other.fileBytes)
            }
        }

        override fun hashCode(): Int {
            var r = name.hashCode()
            r = 31 * r + value.hashCode()
            r = 31 * r + fileName.hashCode()
            r = 31 * r + contentType.hashCode()
            r = 31 * r + (fileBytes?.contentHashCode() ?: 0)
            return r
        }
    }

    // 文本分片
    fun text(name: String, value: String): Part = Part(name = name, value = value)

    // 文件分片；fileName 必须是带扩展名的完整名
    fun file(name: String, bytes: ByteArray, fileName: String, contentType: String = ""): Part =
        Part(name = name, fileBytes = bytes, fileName = fileName, contentType = contentType)

    // 组装成 OkHttp 请求体；空值文本分片自动跳过
    fun build(parts: List<Part>): RequestBody {
        val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
        parts.forEach { part ->
            val bytes = part.fileBytes
            if (bytes != null) {
                val media = part.contentType.ifBlank { mediaTypeFor(part.fileName) }.toMediaType()
                builder.addFormDataPart(part.name, part.fileName, bytes.toRequestBody(media))
            } else if (part.value.isNotEmpty()) {
                builder.addFormDataPart(part.name, part.value)
            }
        }
        return builder.build()
    }

    // 按扩展名猜 MIME（只覆盖 ASR 常见容器）；猜不中一律 application/octet-stream
    fun mediaTypeFor(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "wav" -> "audio/wav"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "mp4" -> "audio/mp4"
        "webm" -> "audio/webm"
        "ogg" -> "audio/ogg"
        "flac" -> "audio/flac"
        "opus" -> "audio/opus"
        else -> "application/octet-stream"
    }

    // JSON 对象 → 文本分片列表（一层键值展平，供只收表单的兼容层用）
    fun fromJsonFields(json: JsonObject): List<Part> = json.entries.mapNotNull { (k, v) ->
        (v as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }?.let { text(k, it) }
    }

    // 供调用方拿 media type 常量
    val FormMediaType: MediaType = MultipartBody.FORM
}
