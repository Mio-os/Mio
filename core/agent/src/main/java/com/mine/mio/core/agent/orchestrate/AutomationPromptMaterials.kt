package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.model.PromptMessage

internal fun List<PromptMessage>.injectAutomationData(
    pre: com.mine.mio.core.domain.automation.RoundAutomationResult?,
    visionEnabled: Boolean,
): List<PromptMessage> {
    if (pre == null) return this
    val text = pre.text.takeIf { it.isNotBlank() }?.let { listOf("【本轮自动化返回的资料】\n$it") }.orEmpty()
    val images = if (visionEnabled) pre.modelImages.map { com.mine.mio.core.model.PromptImage(it) } else emptyList()
    if (text.isEmpty() && images.isEmpty()) return this
    val target = indexOfLast { it.role == "user" }
    return if (target < 0) this + PromptMessage("user", text, images)
    else mapIndexed { index, message ->
        if (index == target) message.copy(texts = message.texts + text, images = message.images + images) else message
    }
}
