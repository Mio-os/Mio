package com.mine.minechat.core.domain.session

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

// 主库事务内登记的通知，在事务返回成功后交付。
class ReplyCommitActions : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ReplyCommitActions>

    private val actions = mutableListOf<() -> Unit>()

    fun add(action: () -> Unit) {
        actions.add(action)
    }

    fun publish(onFailure: (Exception) -> Unit) {
        actions.forEach { action ->
            try {
                action()
            } catch (failure: Exception) {
                onFailure(failure)
            }
        }
    }
}
