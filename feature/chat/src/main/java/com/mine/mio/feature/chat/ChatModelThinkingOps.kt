package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.session.selectThinkingLevel
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 聊天配置区「思考」档位切换的写口：只写当前模型行（模型是唯一真相源，不碰会话快照/助手）。
// 等于协议默认时归一为 null（不把默认烧进库，后续修默认仍能跟随）。
internal class ChatModelThinkingOps(
    private val scope: CoroutineScope,
    private val selection: ChatSelection,
    private val modelRepo: ModelRepository,
    private val providerRepo: Lazy<ProviderRepository>,
    private val onError: (String) -> Unit = {},
) {

    fun select(index: Int) {
        scope.launch {
            runSuspendCatching {
                modelRepo.selectThinkingLevel(selection.currentModelId.value, index, providerRepo.value)
            }.onFailure { err ->
                MineLog.w("ChatModelThinkingOps", "切换思考档位失败: index=$index", err)
                onError(err.message ?: "切换思考档位失败")
            }
        }
    }
}
