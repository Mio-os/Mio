package com.mine.minechat.core.domain.automation

import com.mine.minechat.core.model.RunSource
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

// Only successful reply writes are allowed to trigger end-of-turn automation.
class CompletedReplySource(val source: RunSource?, val context: com.mine.minechat.core.model.RunContext = com.mine.minechat.core.model.RunContext()) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CompletedReplySource>
}
