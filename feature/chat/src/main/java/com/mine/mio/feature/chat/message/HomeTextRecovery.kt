package com.mine.mio.feature.chat.message

import androidx.compose.runtime.compositionLocalOf
import com.mine.mio.core.model.ChatMessage

/** Immutable source target captured before the page resumes. Actual delivery is confirmed
 * exclusively by the timeline's source checkpoint and real page layout receipt. */
internal class HomeTextRecovery(val beforeTail: ChatMessage?, val targetTail: ChatMessage?) {
    val hasBacklog: Boolean = targetTail != null &&
        (beforeTail?.id != targetTail.id || beforeTail.parts != targetTail.parts)

    fun contains(message: ChatMessage): Boolean = targetTail?.let { isMessageSourceContinuation(message, it) } == true
    fun pending(message: ChatMessage?): Boolean = targetTail?.let { target ->
        message == null || !isMessageSourceContinuation(target, message)
    } == true
}

internal val LocalHomeTextRecovery = compositionLocalOf<HomeTextRecovery?> { null }
