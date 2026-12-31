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

private val MediaTaskIdLineRegex = Regex("""(?m)^\s*task_id\s*:\s*(\S+)\s*$""")
private val BackgroundReceiptFooterRegex = Regex("""\r?\n\r?\n\[后台[^\]]*\]""")

/**
 * 媒体任务 ID 单源提取（对齐 Rust `media_generate_video` 与 `media_generate_image_advanced` 真实线协议）：
 * 1. 优先采用后端下发的非空 `jobId`（`ToolCallStatus.BACKGROUNDED` / 已落库后台作业）；
 * 2. 若回执为 JSON（含异步终态在尾部拼接 `\n\n[后台...]` 脚注的载荷），截取首段 JSON 后兼容 camelCase `"taskId"` 与 snake_case `"task_id"`；
 * 3. 若回执为 `media_generate_video` 纯文本，匹配独立行 `task_id: <id>`。
 */
fun extractMediaTaskId(content: String, jobId: String? = null): String? {
    jobId?.trim()?.takeIf(String::isNotEmpty)?.let { return it }
    val trimmed = content.trim()
    if (trimmed.isEmpty()) return null
    val primary = BackgroundReceiptFooterRegex.find(trimmed)
        ?.let { trimmed.substring(0, it.range.first).trim() }
        ?: trimmed
    if (primary.startsWith("{")) {
        val obj = runCatching { Json.parseToJsonElement(primary) as? JsonObject }.getOrNull()
        if (obj != null) {
            val fromJson = (obj["taskId"] ?: obj["task_id"])
                ?.let { it as? JsonPrimitive }
                ?.takeIf { it.isString }
                ?.content
                ?.trim()
                ?.takeIf(String::isNotEmpty)
            if (fromJson != null) return fromJson
        }
    }
    return MediaTaskIdLineRegex.find(primary)
        ?.groupValues
        ?.getOrNull(1)
        ?.trim()
        ?.takeIf(String::isNotEmpty)
}

fun videoReceiptId(receipt: String): String? = extractMediaTaskId(receipt)
