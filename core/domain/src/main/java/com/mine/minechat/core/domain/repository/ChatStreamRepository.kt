package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import kotlinx.coroutines.flow.Flow

/** 流式补全客户端（接口在 domain，实现在 data/remote/chat）。 */
interface ChatStreamRepository {
    fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent>
}