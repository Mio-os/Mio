package com.mine.minechat.core.domain.tool

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

// 派发上下文（过渡期保留）：生成链已改走 TurnIdentity/ToolCallContext 显式实参（#71 M1），
// 本元素只剩非生成路径（CLI/直调/测试）使用；生成入口不得再挂、工具体不得再读。
class AgentSessionContext(
    val sessionId: String,
    val replyId: String?,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AgentSessionContext>
}