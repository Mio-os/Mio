package com.mine.minechat.core.model

/**
 * 主页统计快照（**一次性聚合结果，非实时流**；口径权威定义见 `design/功能/主页统计/方案.md` §4）。
 *
 * - [todayTokens] / [totalTokens] = `SUM(prompt_tokens) + SUM(completion_tokens)`；**cached 不并入**
 *   （[TokenUsage.cachedTokens] 是 [TokenUsage.promptTokens] 其中命中的缓存部分，并入即重复计）。
 *   token **不按 `is_selected` 过滤**——被重生成/放弃/编辑替换的版本，token 是真实烧掉的。
 * - [todayMessages] / [totalMessages] = `COUNT(*) WHERE role = 'User' AND is_selected = 1`
 *   （只算用户发出的消息、只算当前分支；编辑会新增同轮版本行，不过滤则虚增）。
 * - 「今日」= 设备本地时区当日零点起。
 *
 * 用 [Long] 而非 [Int]：SUM 结果与计数在长跑用户上会远超 Int 上限。
 */
data class UsageStats(
    val todayTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val todayMessages: Long = 0L,
    val totalMessages: Long = 0L,
)