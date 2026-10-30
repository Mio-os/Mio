package com.mine.minechat.core.network.codec.request

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * `application/json` 请求体构造（codec 层·请求侧）。
 *
 * 与 [MultipartForm] 并列：这两块是**所有**非流式请求的载体底座。
 * 上层协议只声明「用哪块」，不自己拼。
 *
 * ## 为什么单列一个件
 *
 * 此前各能力（embedding / rerank / imagegen / tts）都各自写
 * `json.encodeToString(...).toRequestBody("application/json".toMediaType())`——
 * 同一件事写四遍。抽出来之后，**换序列化实现或换 MediaType 只改一处**。
 *
 * 与 `transport` 的分工：本件只负责「对象 → RequestBody」，**不管鉴权、地址、判错**
 * （那些在 [com.mine.minechat.core.network.transport]）。
 */
internal object JsonBody {

    /** 宽松序列化：忽略未知字段，避免上游加字段就炸。 */
    private val json = Json { ignoreUnknownKeys = true }

    /** 宽 MediaType（全项目统一；个别网关要 charset 时会自动补）。 */
    val MediaType = "application/json".toMediaType()

    /** 把 JSON 对象编码为请求体。 */
    fun of(payload: JsonObject): RequestBody =
        json.encodeToString(JsonObject.serializer(), payload).toRequestBody(MediaType)
}
