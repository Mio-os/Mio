package com.mine.mio.core.domain.automation

import com.mine.mio.core.model.RunSource
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

// Only successful reply writes are allowed to trigger end-of-turn automation.
class CompletedReplySource(val source: RunSource?, val context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext()) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CompletedReplySource>
}
