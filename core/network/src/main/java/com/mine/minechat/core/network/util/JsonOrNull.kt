package com.mine.minechat.core.network.util

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * null-safe JSON 取值（对齐 MR common/http/Json.kt）：
 * 字段为 JSON `null`（JsonNull）或类型不符时返回 Kotlin `null`，不抛异常。
 * 与 kotlinx.serialization 自带的 jsonObject/jsonArray/jsonPrimitive 相对——后者遇到 JsonNull 会抛
 * IllegalStateException（"Element … is not a JsonObject"），网关在非尾 chunk 常回 `"usage": null`，
 * 故解析增量 / 用量一律走这三个 OrNull 版本。
 */
internal val JsonElement.jsonObjectOrNull: JsonObject?
    get() = this as? JsonObject

internal val JsonElement.jsonArrayOrNull: JsonArray?
    get() = this as? JsonArray

internal val JsonElement.jsonPrimitiveOrNull: JsonPrimitive?
    get() = this as? JsonPrimitive