package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.session.selectThinkingLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 聊天配置区「思考」档位切换的写口：只写当前模型行（模型是唯一真相源，不碰会话快照/助手）。
// 等于协议默认时归一为 null（不把默认烧进库，后续修默认仍能跟随）。
internal class ChatModelThinkingOps(
    private val scope: CoroutineScope,
    private val selection: ChatSelection,
    private val modelRepo: ModelRepository,
    private val providerRepo: Lazy<ProviderRepository>,
) {

    fun select(index: Int) {
        scope.launch {
            modelRepo.selectThinkingLevel(selection.currentModelId.value, index, providerRepo.value)
        }
    }
}
