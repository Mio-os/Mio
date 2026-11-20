package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.PromptMessage
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

class RequestSnapshot(val capture: (List<PromptMessage>) -> String?) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RequestSnapshot>
}
