package com.mine.minechat.core.subagent.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 子代理会话头（工具异步 T4 独立桶 subagent.db）：一个父聊天会话 × N 个子代理；
 * 子代理之间用 [parentSubagentId] 成树（深度链 ≤3）。
 * 依据 = 父会话 UUID；锚 = 本行 id；生命周期 = 持久（父会话删除级联、进程死启动对账改 INTERRUPTED）。
 */
@Entity(
    tableName = "subagent_sessions",
    indices = [Index("parentSessionId"), Index("status")],
)
data class SubagentSessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "parentSessionId") val parentSessionId: String,
    @ColumnInfo(name = "parentSubagentId") val parentSubagentId: String?,
    val depth: Int,
    val task: String,
    @ColumnInfo(name = "description") val description: String? = null,
    val status: String,
    @ColumnInfo(name = "modelId") val modelId: String?,
    @ColumnInfo(name = "providerId") val providerId: String?,
    @ColumnInfo(name = "createdAt") val createdAt: Long,
    @ColumnInfo(name = "finishedAt") val finishedAt: Long?,
    val error: String?,
    @ColumnInfo(name = "finalText") val finalText: String?,
    @ColumnInfo(name = "usagePromptTokens") val usagePromptTokens: Int?,
    @ColumnInfo(name = "usageCompletionTokens") val usageCompletionTokens: Int?,
)

/** 子代理会话消息（user/assistant/tool 全量；[seq] = 会话内顺序，唯一递增）。 */
@Entity(
    tableName = "subagent_messages",
    indices = [Index("subagentId", "seq")],
)
data class SubagentMessageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "subagentId") val subagentId: String,
    val seq: Int,
    val role: String,
    val text: String,
    /** 该回合模型思考原文（T4 子会话页面展示）。 */
    val reasoning: String?,
    @ColumnInfo(name = "toolCallsJson") val toolCallsJson: String?,
    @ColumnInfo(name = "toolCallId") val toolCallId: String?,
    @ColumnInfo(name = "toolName") val toolName: String?,
    @ColumnInfo(name = "createdAt") val createdAt: Long,
)
