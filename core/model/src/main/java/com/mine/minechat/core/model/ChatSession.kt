package com.mine.minechat.core.model

/**
 * 会话（属于某个助手）。核心展示字段 [id] + [title]；
 * [assistantId] / [modelId] / 时间戳接 data 层后承载持久化（建会话、切模型、按活跃排序）。
 */
data class ChatSession(
    val id: String,
    val title: String,
    val assistantId: String = "",
    val modelId: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val pinned: Boolean = false,
)