package com.mine.minechat.core.domain.session

import com.mine.minechat.core.domain.greeting.GreetingPreview
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SessionConfig

data class NewChat(
    val assistantId: String,
    val modelId: String = "",
    val workspace: SessionConfig? = null,
)

data class SendChat(
    val sessionId: String?,
    val newChat: NewChat,
    val parts: List<ChatMessagePart>,
    val requestId: String,
    val greeting: GreetingPreview? = null,
) {
    val messageId: String get() = "user_$requestId"
}

sealed interface SendChatResult {
    data class Accepted(val sessionId: String, val runId: String, val queued: Boolean) : SendChatResult
    data class Rejected(val message: String) : SendChatResult
}

interface SessionSendCommands {
    suspend fun create(input: NewChat): ChatSession
    suspend fun send(input: SendChat): SendChatResult
}
