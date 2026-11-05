package com.mine.minechat.core.network.codec.request

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

// application/json 请求体构造（codec 层·请求侧，非流式请求的载体底座；不管鉴权/地址/判错）
internal object JsonBody {

    // 宽松序列化：忽略未知字段
    private val json = Json { ignoreUnknownKeys = true }

    // 宽 MediaType（全项目统一）
    val MediaType = "application/json".toMediaType()

    // 把 JSON 对象编码为请求体
    fun of(payload: JsonObject): RequestBody =
        json.encodeToString(JsonObject.serializer(), payload).toRequestBody(MediaType)
}
