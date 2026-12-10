package com.mine.mio.core.domain.generation

import com.mine.mio.core.comfy.ComfyOffer
import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.model.generation.ImageCreationSource
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 生图/视频生成领域端口与回执编解码收口。

fun interface ComfyDefinitions {
    suspend fun read(base: String, key: String): JsonObject
}

fun interface ComfyProfileTest {
    suspend fun verify(base: String, key: String, graph: ComfyWorkflow, args: JsonObject, video: Boolean): String
}

@Serializable
data class ImageJob(
    val id: String,
    val owner: String,
    val state: String,
    val detail: String = "",
    val image: String? = null,
)

interface ComfyImageJobs {
    val jobs: Flow<List<ImageJob>>
    suspend fun submit(source: ImageCreationSource, args: JsonObject, owner: String, operation: String, offer: ComfyOffer? = null): ImageJob
    suspend fun get(id: String, owner: String): ImageJob?
    suspend fun resume(id: String, owner: String)
    suspend fun run()
}

fun ImageJob.receipt() = buildJsonObject {
    put("task_id", JsonPrimitive(id))
    put("kind", JsonPrimitive("image"))
    put("status", JsonPrimitive(state))
    image?.let { put("work", JsonPrimitive(it)) }
    if (detail.isNotEmpty()) put("detail", JsonPrimitive(detail))
}.toString()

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
