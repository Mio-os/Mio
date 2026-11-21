package com.mine.minechat.core.domain.generation

import kotlinx.serialization.json.*

fun VideoTask.receipt(): String = buildJsonObject {
    put("task_id", id)
    put("status", phase.name.lowercase())
    reference?.let { put("work", it) }
    if (detail.isNotBlank()) put("message", detail)
}.toString()

fun videoReceiptId(receipt: String): String? = runCatching {
    val json = Json.parseToJsonElement(receipt).jsonObject
    json.getValue("task_id").jsonPrimitive.takeIf { it.isString && it.content.isNotBlank() }?.content
}.getOrNull()
