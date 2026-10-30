package com.mine.minechat.core.network.codec.request

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * `multipart/form-data` 请求体构造（codec 层·请求侧）。
 *
 * ## 为什么现在才建
 *
 * 传输层重构时**刻意没建** `codec/request/Multipart`——当时只有 JSON 一种请求体，
 * 提前建等于造空壳。ASR 是第一个真实消费方（音频文件必须走 multipart），此时才建。
 * 这条判断的可验证痕迹：`Transport` 三件落地时 `codec/` 下只有 `stream/` 一个子包。
 *
 * ## 与 JSON 请求体的分工
 *
 * | | 编码方式 | 消费方 |
 * |---|---|---|
 * | [JsonBody] 之类 | `application/json` 单段 | chat / embedding / rerank / imagegen / tts |
 * | 本件 | `multipart/form-data` 多段（含二进制） | **asr**（音频文件 + 文本字段） |
 *
 * ## 一个必须遵守的服务端约束
 *
 * **文件名必须带扩展名**。OpenAI 兼容接口靠文件名判容器格式，传 `audio` 不带 `.wav`
 * 时部分兼容层直接 400；传错扩展名（wav 内容叫 `.mp3`）会让服务端按 mp3 解析而失败。
 * 故本件把 [Part.fileName] 设为**必填**而不是有默认值。
 */
internal object MultipartForm {

    /** 一个 multipart 分片：文本字段（[fileBytes] 为 null）或文件字段（非 null）。 */
    data class Part(
        val name: String,
        val value: String = "",
        /** 非 null = 文件分片 */
        val fileBytes: ByteArray? = null,
        /** 文件名**必须带扩展名**（服务端据此判格式）；文本分片忽略此字段 */
        val fileName: String = "",
        /** 文件 MIME；空则按扩展名猜（见 [mediaTypeFor]） */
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

    /** 文本分片。 */
    fun text(name: String, value: String): Part = Part(name = name, value = value)

    /** 文件分片；[fileName] 必须是带扩展名的完整名。 */
    fun file(name: String, bytes: ByteArray, fileName: String, contentType: String = ""): Part =
        Part(name = name, fileBytes = bytes, fileName = fileName, contentType = contentType)

    /**
     * 组装成 OkHttp 的请求体。
     *
     * 空值文本分片**自动跳过**：OpenAI 兼容接口对「存在但为空」的可选字段处理不一
     * （`language: ""` 有的报 400 有的忽略），不放进去最稳。
     */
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

    /**
     * 按扩展名猜 MIME。
     *
     * 只覆盖 ASR 会遇到的几种容器（wav 最稳、mp3 最常见、其余是浏览器/录音产出的格式）。
     * 猜不中一律 `application/octet-stream`——多数服务端仍会按文件名判格式，比瞎猜一个
     * 具体 MIME 更安全。
     */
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

    /**
     * JSON 对象 → 文本分片列表（把扁平 JSON 展平进 multipart，供个别只收表单的兼容层用）。
     *
     * 只处理一层键值：ASR 没有嵌套结构，为不存在的场景写递归是过度设计。
     */
    fun fromJsonFields(json: JsonObject): List<Part> = json.entries.mapNotNull { (k, v) ->
        (v as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }?.let { text(k, it) }
    }

    /** 供调用方拿 media type 常量（避免各自写字面量）。 */
    val FormMediaType: MediaType = MultipartBody.FORM
}
