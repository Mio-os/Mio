package com.mine.minechat.core.model

/**
 * 一次会话时间线读取的完整结果（2026-09-25 性能整改）：
 * 把原来「两次独立全树扫描」（消息树 + 版本图）合并为**单事务一次读**的返回体，
 * 二者出自同一快照 ⇒ 不再出现「版本图里有一个当前树不存在的版本 id」这类跨快照脏读。
 *
 * [messages] = 当前选中路径（active path，按发送时间序，供渲染与历史提示词）；
 * [versions] = 每个消息 id → 其同轮**全部**版本 id（有序，左右切换时遍历；单版本只有自身）。
 * 注意 [versions] 的键是**组内每个 id**（非只映射组代表）——消费方可能拿任意版本 id 查（对齐 ST 语义）。
 */
data class SessionTimeline(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
)