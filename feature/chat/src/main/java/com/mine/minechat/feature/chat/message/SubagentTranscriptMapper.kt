package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.TokenUsage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 子会话 transcript → 主聊天同款消息（2026-10-22 真继承·整轮聚合修订）：
 * **整个子代理运行 = 一条 assistant ChatMessage**，parts 按发生序累积
 * [Thinking, Text?, Tool, Thinking, …, Text(终稿)]——与主聊天一次工具回环生成的消息同构。
 * 于是分组（groupMessageParts）、**块装箱（>3 可折块进 FoldedBoxCard）**、终稿在盒外，
 * 全部经同一个 MessageBubble 管线免费获得。
 * [usage] 挂在聚合消息上 → MessageStatsLine 同款统计行（stats=null 时优雅降级只画 token 块）。
 */
internal fun List<SubagentMessage>.toChatMessages(usage: TokenUsage? = null): List<ChatMessage> {
    val out = mutableListOf<ChatMessage>()
    val parts = mutableListOf<ChatMessagePart>()
    var thinking: String? = null

    fun flushThinking() {
        val content = thinking
        if (!content.isNullOrBlank()) {
            parts += ChatMessagePart.Thinking(content = content, finishedAt = 1L)
            thinking = null
        }
    }

    for (message in this) {
        when (message.role) {
            "system" -> Unit // 系统提示词不展示（与主聊天一致）
            "reasoning" -> thinking = (thinking ?: "") + message.text
            "user" -> out += ChatMessage(
                id = message.id,
                role = ChatRole.User,
                parts = listOf(ChatMessagePart.Text(message.text)),
                createdAt = message.createdAt,
            )
            "assistant" -> {
                // 顺序对齐主聊天一轮内 parts 序：思考 → 正文 → 工具调用
                flushThinking()
                if (message.text.isNotBlank()) parts += ChatMessagePart.Text(message.text)
                toolCallsOf(message.toolCallsJson).forEach { (name, arguments) ->
                    parts += ChatMessagePart.Tool(name = name, arguments = arguments)
                }
            }
            "tool" -> {
                val name = message.toolName ?: "tool"
                val index = parts.indexOfLast { it is ChatMessagePart.Tool && it.name == name && it.content.isEmpty() }
                if (index >= 0) {
                    parts[index] = ChatMessagePart.Tool(
                        name = name,
                        content = message.text,
                        arguments = (parts[index] as ChatMessagePart.Tool).arguments,
                    )
                } else {
                    parts += ChatMessagePart.Tool(name = name, content = message.text)
                }
            }
        }
    }
    flushThinking()
    if (parts.isNotEmpty()) {
        out += ChatMessage(
            id = "turn",
            role = ChatRole.Assistant,
            parts = parts.toList(),
            usage = usage,
            createdAt = firstOrNull { it.role != "system" }?.createdAt ?: 0L,
        )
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
