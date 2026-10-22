package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.SubagentMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 子会话 transcript → 主聊天同款消息（2026-10-22「真继承」第一步）：
 * 渲染层不再用私有 ChatBubble/ReasoningBlock，而是把 subagent_messages 映射成
 * `ChatMessage + ChatMessagePart`（Thinking/Text/Tool），喂给主聊天同一套消息渲染件。
 * 规则：reasoning 暂存并挂到紧随其后的 assistant 的 Thinking part；tool 结果回填同名 Tool part。
 */
internal fun List<SubagentMessage>.toChatMessages(): List<ChatMessage> {
    val out = mutableListOf<ChatMessage>()
    var thinking: String? = null
    for (message in this) {
        when (message.role) {
            "system" -> Unit
            "reasoning" -> thinking = message.text
            "user" -> {
                thinking = null
                out += ChatMessage(
                    id = message.id,
                    role = ChatRole.User,
                    parts = listOf(ChatMessagePart.Text(message.text)),
                    createdAt = message.createdAt,
                )
            }
            "assistant" -> {
                val parts = mutableListOf<ChatMessagePart>()
                val thought = thinking
                if (!thought.isNullOrBlank()) {
                    parts += ChatMessagePart.Thinking(content = thought, finishedAt = message.createdAt)
                    thinking = null
                }
                toolCallsOf(message.toolCallsJson).forEach { (name, arguments) ->
                    parts += ChatMessagePart.Tool(name = name, arguments = arguments)
                }
                if (message.text.isNotBlank()) parts += ChatMessagePart.Text(message.text)
                out += ChatMessage(
                    id = message.id,
                    role = ChatRole.Assistant,
                    parts = parts,
                    createdAt = message.createdAt,
                )
            }
            "tool" -> {
                val name = message.toolName ?: "tool"
                val last = out.lastOrNull()
                val index = last?.parts?.indexOfLast { it is ChatMessagePart.Tool && it.name == name && it.content.isEmpty() } ?: -1
                if (last != null && last.role == ChatRole.Assistant && index >= 0) {
                    val parts = last.parts.toMutableList()
                    parts[index] = ChatMessagePart.Tool(name = name, content = message.text, arguments = (parts[index] as ChatMessagePart.Tool).arguments)
                    out[out.size - 1] = last.copy(parts = parts)
                } else {
                    out += ChatMessage(
                        id = message.id,
                        role = ChatRole.Assistant,
                        parts = listOf(ChatMessagePart.Tool(name = name, content = message.text)),
                        createdAt = message.createdAt,
                    )
                }
            }
        }
    }
    return out
}

private fun toolCallsOf(json: String?): List<Pair<String, String>> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        Json.parseToJsonElement(json).jsonArray.mapNotNull { element ->
            val obj = element.jsonObject
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            name to (obj["arguments"]?.toString() ?: "")
        }
    }.getOrDefault(emptyList())
}
