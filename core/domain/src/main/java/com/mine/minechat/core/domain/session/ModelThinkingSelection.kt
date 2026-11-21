package com.mine.minechat.core.domain.session

import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking

suspend fun ModelRepository.selectThinkingLevel(modelId: String, index: Int, providers: ProviderRepository) {
    if (modelId.isBlank()) return
    val model = getById(modelId) ?: return
    val type = providers.getById(model.providerId)?.type ?: ProviderType.OpenAI
    val next = nextThinkingSelection(model.thinking, type, index)
    if (next != model.thinking) upsert(model.copy(thinking = next))
}

fun nextThinkingSelection(
    current: ThinkingConfig?,
    type: ProviderType,
    index: Int,
): ThinkingConfig? {
    val base = current ?: type.defaultThinking()
    val selected = index.coerceIn(0, base.levels.lastIndex.coerceAtLeast(0))
    val next = if (selected == base.selectedIndex) base else base.copy(selectedIndex = selected)
    return if (next == type.defaultThinking()) null else next
}
