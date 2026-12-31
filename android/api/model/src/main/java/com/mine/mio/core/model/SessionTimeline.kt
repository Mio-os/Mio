package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 一次会话时间线读取的完整结果（单事务一次读，避免跨快照脏读）：
// messages = 当前选中路径（渲染与历史提示词）；versions = 每个消息 id → 同轮全部版本 id（键是组内每个 id）
@Serializable
data class SessionTimeline(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
)
