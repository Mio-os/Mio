package com.mine.minechat.core.domain.generation

import com.mine.minechat.core.model.generation.ImageCreationSource
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable data class ImageJob(val id: String, val owner: String, val state: String, val detail: String = "", val image: String? = null)
interface ComfyImageJobs {
    val jobs: Flow<List<ImageJob>>
    suspend fun submit(source: ImageCreationSource, args: JsonObject, owner: String, operation: String, offer: com.mine.minechat.core.comfy.ComfyOffer? = null): ImageJob
    suspend fun get(id: String,owner: String): ImageJob?
    suspend fun resume(id: String,owner: String)
    suspend fun run()
}

fun ImageJob.receipt() = kotlinx.serialization.json.buildJsonObject {
    put("task_id", kotlinx.serialization.json.JsonPrimitive(id))
    put("kind", kotlinx.serialization.json.JsonPrimitive("image"))
    put("status", kotlinx.serialization.json.JsonPrimitive(state))
    image?.let { put("work", kotlinx.serialization.json.JsonPrimitive(it)) }
    if (detail.isNotEmpty()) put("detail", kotlinx.serialization.json.JsonPrimitive(detail))
}.toString()
