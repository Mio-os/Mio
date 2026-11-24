package com.mine.mio.core.model

import kotlinx.serialization.Serializable

/** 已获真实 usage 的请求覆盖到的回复位置；其后新增的工具结果与半截输出尚未计入 usage。 */
@Serializable
data class ReplyContextBudget(
    val promptTokens: Int,
    val completionTokens: Int,
    val coveredReplyTokens: Int,
)
