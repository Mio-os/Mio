package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptMessage

internal fun List<ChatMessagePart>.adaptMaterialsForModel(model: ModelInfo): List<ChatMessagePart> = map { part ->
    when {
        part is ChatMessagePart.Image && Modality.IMAGE !in model.inputModalities -> ChatMessagePart.Text("图片：${part.url}")
        part is ChatMessagePart.Deliverable -> ChatMessagePart.Text("交付文件：${part.description} ${part.path}")
        else -> part
    }
}

internal fun List<ChatMessagePart>.overrideInputText(text: String?): List<ChatMessagePart> {
    if (text == null || isEmpty()) return this
    val nonText = filterNot { it is ChatMessagePart.Text }
    return listOf(ChatMessagePart.Text(text)) + nonText
}

internal fun List<ChatMessage>.overrideTailUserText(userMessageId: String?, text: String?): List<ChatMessage> {
    if (text == null || userMessageId.isNullOrBlank()) return this
    val idx = indexOfLast { it.id == userMessageId && it.role == ChatRole.User }
    if (idx < 0) return this
    return mapIndexed { i, msg ->
        if (i == idx) msg.copy(parts = msg.parts.overrideInputText(text)) else msg
    }
}

internal fun List<PromptMessage>.injectBeforeTurnPromptAdditions(
    promptAdditions: List<String>,
    modelImages: List<String>,
    visionEnabled: Boolean,
): List<PromptMessage> {
    val text = promptAdditions
        .filter { it.isNotBlank() }
        .joinToString("\n\n")
        .takeIf { it.isNotBlank() }
        ?.let { listOf("【本轮前置补充资料】\n$it") }
        .orEmpty()
    val images = if (visionEnabled) modelImages.map(::PromptImage) else emptyList()
    if (text.isEmpty() && images.isEmpty()) return this
    val target = indexOfLast { it.role == "user" }
    return if (target < 0) this + PromptMessage("user", text, images)
    else mapIndexed { index, message ->
        if (index == target) message.copy(texts = message.texts + text, images = message.images + images) else message
    }
}
