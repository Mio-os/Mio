package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.compositionLocalOf
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole

// 统一消息呈现相位：外壳（头像/快捷栏/统计栏）、过程折叠与正文共用同一相位，消灭 T0/T1 错拍。
// core:contentui 不反向依赖本模块，由 MessageBubble 按 phase.isActive 向下提供 LocalBodyStreaming。
internal enum class MessagePhase {
    Pending,
    Streaming,
    HandingOff,
    Settled;

    val isActive: Boolean get() = this == Streaming || this == HandingOff
}

internal fun resolveMessagePhase(
    message: ChatMessage,
    isLast: Boolean,
    generating: Boolean,
    finishing: Boolean,
): MessagePhase = when {
    message.role == ChatRole.User -> if (message.createdAt == 0L) MessagePhase.Pending else MessagePhase.Settled
    finishing -> MessagePhase.HandingOff
    generating && isLast -> if (message.parts.isEmpty()) MessagePhase.Pending else MessagePhase.Streaming
    else -> MessagePhase.Settled
}

internal val LocalMessagePhase = compositionLocalOf { MessagePhase.Settled }
internal val LocalFinishingReplies = compositionLocalOf<Set<String>> { emptySet() }
internal val LocalFinishingReply = compositionLocalOf { false }
internal val LocalFullReplyBody = compositionLocalOf { false }
