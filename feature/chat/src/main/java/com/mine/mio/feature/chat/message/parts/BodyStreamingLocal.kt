package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole

// 单轨消息呈现相位（对齐大厂 Pending / Streaming / Settled 三态，彻底废除 HandingOff 冻结态）：
// 本地打字机排空（Drain）由气泡级 BubbleDrainTracker 与 ContentDelivery 协同承担。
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

// 气泡级前端排空追踪器：统计本气泡内仍在打字机排空中的正文块数；
// 仅当后端结束且排空归零时，操作栏等终态 Chrome 才同步显现；离场自动释放永不卡死。
internal class BubbleDrainTracker {
    private var activeCount by mutableIntStateOf(0)
    val draining: Boolean get() = activeCount > 0

    fun acquire(): AutoCloseable {
        activeCount++
        return AutoCloseable { activeCount = (activeCount - 1).coerceAtLeast(0) }
    }
}

internal val LocalMessagePhase = compositionLocalOf { MessagePhase.Settled }
internal val LocalBubbleDrainTracker = compositionLocalOf<BubbleDrainTracker?> { null }
internal val LocalFullReplyBody = compositionLocalOf { false }
