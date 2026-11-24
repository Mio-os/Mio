package com.mine.mio.core.flow.execution

import com.mine.mio.core.flow.formatInfoResults
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.FlowTaskExecution

internal data class FlowMainPrompt(
    val history: List<ChatMessage>,
    val userInput: List<ChatMessagePart>,
    val addedHistory: List<ChatMessage>,
)

// 顺序严格为原历史 → 当前用户输入 → 一条助手汇聚消息。
// 并行结果已在历史中，传空 userInput，防止组装器再在助手消息后追加一次用户输入。
internal fun flowMainPrompt(
    id: String,
    history: List<ChatMessage>,
    input: String,
    results: List<FlowTaskExecution>,
    attachments: List<ChatMessagePart> = emptyList(),
): FlowMainPrompt {
    val userParts = buildList {
        if (input.isNotBlank() || attachments.isEmpty()) add(ChatMessagePart.Text(input))
        addAll(attachments)
    }
    val additions = buildList {
        add(ChatMessage("$id/input", ChatRole.User, userParts))
        if (results.isNotEmpty()) add(ChatMessage("$id/info", ChatRole.Assistant,
            listOf(ChatMessagePart.Text(formatInfoResults(results)))))
    }
    return if (results.isEmpty()) FlowMainPrompt(history, userParts, additions)
    else FlowMainPrompt(history + additions, emptyList(), additions)
}
