package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.compositionLocalOf
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole

// 单轨消息呈现相位（Pending / Streaming / Settled 三态）：
// 流式平滑发货由上游 AdaptiveDeltaDepot 承担，滚动追底由 StickToBottomSpring 承担，不再存在本地打字机排空层。
internal enum class MessagePhase {
    Pending,
    Streaming,
    Settled;

    val isActive: Boolean get() = this == Streaming
}

internal fun resolveMessagePhase(
    message: ChatMessage,
    isLast: Boolean,
    generating: Boolean,
): MessagePhase = when {
    message.role == ChatRole.User -> if (message.createdAt == 0L) MessagePhase.Pending else MessagePhase.Settled
    generating && isLast -> if (message.parts.isEmpty()) MessagePhase.Pending else MessagePhase.Streaming
    else -> MessagePhase.Settled
}

internal val LocalMessagePhase = compositionLocalOf { MessagePhase.Settled }
