package com.mine.minechat.core.domain.tool

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

// 派发上下文：协程上下文里携带「我正在哪条会话干活」；replyId = 本轮助手消息 id，作子会话出生锚。
class AgentSessionContext(
    val sessionId: String,
    val replyId: String?,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AgentSessionContext>
}