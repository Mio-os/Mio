package com.mine.mio.core.tools.local

import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.receipt
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.model.*
import java.util.UUID
import kotlinx.serialization.json.*

internal fun comfyOperation(call: ToolCallContext) = JsonArray(
    listOf(
        call.flowTaskId,
        call.toolScopeId,
        call.replyId,
        call.toolRound?.toString(),
        call.callId?.takeIf(String::isNotBlank) ?: UUID.randomUUID().toString(),
    ).map { JsonPrimitive(it) },
).toString()

/** Resolve only images attached to the user turn that initiated this call. */
class ComfyAttachments(private val messages: MessageRepository, private val media: MediaRepository) {
    suspend fun resolve(graph: ComfyWorkflow, args: JsonObject, call: ToolCallContext): JsonObject {
        val aliases = graph.parameters.filter { it.type == "image" }.mapNotNull { parameter ->
            val raw = (args[parameter.key] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            if (raw.startsWith("attachment:")) parameter.key to raw.removePrefix("attachment:") else null
        }
        if (aliases.isEmpty()) return args
        val user = call.userMessageId?.let { messages.automationUser(call.sessionId, it) }
        val images = user?.parts.orEmpty().filterIsInstance<ChatMessagePart.Image>()
        val resolved = args.toMutableMap()
        for ((key, index) in aliases) {
            val number = index.toIntOrNull()
            require(number != null && number in 1..images.size) { "本轮没有对应序号的图片附件" }
            resolved[key] = JsonPrimitive(media.registerImage(images[number - 1].url))
        }
        return JsonObject(resolved)
    }
}

class ComfyImageQuery(private val jobs: ComfyImageJobs) : Tool {
    override val definition = ToolDefinition(
        "get_image_task",
        "查询本会话的图片任务，完成后返回图库作品。$MEDIA_QUERY_INSTRUCTION",
        buildJsonObject {
            put("type", "object")
            put("additionalProperties", false)
            putJsonObject("properties") { putJsonObject("task_id") { put("type", "string") } }
            putJsonArray("required") { add("task_id") }
        },
        ToolSource.LOCAL,
        ADVANCED_IMAGE_TOOL_ID,
        access = ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = (arguments["task_id"] as? JsonPrimitive)?.contentOrNull
        if (id == null || runSuspendCatching { UUID.fromString(id) }.isFailure) {
            return ToolResultContent("任务标识无效", isError = true)
        }
        val job = jobs.get(id, "session:" + call.sessionId)
            ?: return ToolResultContent("找不到此会话的图片任务", isError = true)
        return ToolResultContent(mediaTaskReceipt(job.receipt()), images = listOfNotNull(job.image))
    }
}
