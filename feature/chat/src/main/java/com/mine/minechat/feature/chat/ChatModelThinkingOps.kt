package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 聊天配置区「思考」档位切换的写口：**只写当前模型行**。
 *
 * 模型是思考的唯一真相源——这里不碰会话快照、不碰助手，也不缓存副本；
 * 选中档 = `model.thinking_config.selectedIndex`，因此提供商模型编辑页、跨会话读到的都是同一份。
 * 等于协议默认时归一为 null（不把默认烧进库，后续修默认仍能跟随）。
 */
internal class ChatModelThinkingOps(
    private val scope: CoroutineScope,
    private val selection: ChatSelection,
    private val modelRepo: ModelRepository,
    private val providerRepo: Lazy<ProviderRepository>,
) {

    fun select(index: Int) {
        scope.launch {
            val modelId = selection.currentModelId.value
            if (modelId.isBlank()) return@launch
            val model = modelRepo.getById(modelId) ?: return@launch
            val type = providerRepo.value.getById(model.providerId)?.type ?: ProviderType.OpenAI
            val next = nextThinkingSelection(model.thinking, type, index)
            if (next == model.thinking) return@launch
            modelRepo.upsert(model.copy(thinking = next))
        }
    }
}

/**
 * 档位切换的纯函数（JVM 可测）：
 * 基座 = 当前模型那份配置，缺省才回退协议默认；越界钳回；等于协议默认 ⇒ null。
 */
internal fun nextThinkingSelection(
    current: ThinkingConfig?,
    type: ProviderType,
    index: Int,
): ThinkingConfig? {
    val base = current ?: type.defaultThinking()
    val selected = index.coerceIn(0, base.levels.lastIndex.coerceAtLeast(0))
    val next = if (selected == base.selectedIndex) base else base.copy(selectedIndex = selected)
    return if (next == type.defaultThinking()) null else next
}
