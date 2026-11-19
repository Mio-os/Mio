package com.mine.minechat.core.tools.local

import com.mine.minechat.core.comfy.ComfyWorkflow
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.serialization.json.*

/** Resolve only images attached to the user turn that initiated this call. */
class ComfyAttachments(private val messages: MessageRepository,private val media: MediaRepository) {
    suspend fun resolve(graph: ComfyWorkflow,args: JsonObject,call: ToolCallContext): JsonObject {
        val aliases = graph.parameters.filter { it.type=="image" }.mapNotNull { parameter ->
            val raw = (args[parameter.key] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            if (raw.startsWith("attachment:")) parameter.key to raw.removePrefix("attachment:") else null
        }
        if (aliases.isEmpty()) return args
        val user = call.userMessageId?.let { messages.automationUser(call.sessionId,it) }
        val images = user?.parts.orEmpty().filterIsInstance<ChatMessagePart.Image>()
        val resolved = args.toMutableMap()
        for ((key,index) in aliases) {
            val number = index.toIntOrNull()
            require(number != null && number in 1..images.size) { "本轮没有对应序号的图片附件" }
            resolved[key] = JsonPrimitive(media.registerImage(images[number-1].url))
        }
        return JsonObject(resolved)
    }
}
