package com.mine.minechat.core.domain.automation

import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.SessionConfig

interface RoundAutomation {
    suspend fun before(
        identity: TurnIdentity,
        assistant: Assistant,
        config: SessionConfig,
        modelId: String,
        history: List<ChatMessage>,
        input: List<ChatMessagePart>,
    ): RoundAutomationResult

    fun after(sessionId: String, replyId: String, source: RunSource?, context: com.mine.minechat.core.model.RunContext = com.mine.minechat.core.model.RunContext(), onAttached: suspend () -> Unit)
}

data class RoundAutomationResult(
    val text: String = "",
    val attachments: List<ChatMessagePart> = emptyList(),
    val modelImages: List<String> = emptyList(),
)
