package com.mine.mio.core.domain.automation

import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig

interface RoundAutomation {
    suspend fun before(
        identity: TurnIdentity,
        assistant: Assistant,
        config: SessionConfig,
        modelId: String,
        history: List<ChatMessage>,
        input: List<ChatMessagePart>,
        onActivity: (String) -> Unit = {},
    ): RoundAutomationResult

    fun after(sessionId: String, replyId: String, source: RunSource?, context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(), onAttached: suspend () -> Unit)
}

data class RoundAutomationResult(
    val text: String = "",
    val attachments: List<ChatMessagePart> = emptyList(),
    val modelImages: List<String> = emptyList(),
)
