package com.mine.minechat.core.domain.automation

import com.mine.minechat.core.model.RunSource
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

fun interface AfterRunImage {
    fun enqueue(sessionId: String, replyId: String, source: RunSource?, onAttached: suspend () -> Unit)
}

// Marks only the terminal persist call. The writer supplies the actual persisted reply ID.
class CompletedReplySource(val source: RunSource?) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CompletedReplySource>
}
