package com.mine.mio.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 会话身份、谱系和工作区运行状态。助手改为可选挂载（删助手只置 NULL，绝不级联删会话）。
@Entity(
    tableName = "session",
    foreignKeys = [
        ForeignKey(
            entity = AssistantEntity::class,
            parentColumns = ["id"],
            childColumns = ["assistant_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("assistant_id"), Index("parent_session_id")],
)
data class SessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "assistant_id") val assistantId: String? = null,
    val title: String,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
    val pinned: Boolean = false,
    // 直接父会话 id：主会话 null、子会话非 null；主/子种类由 sessionType 显式标记。
    @ColumnInfo(name = "parent_session_id") val parentSessionId: String? = null,
    // 出生锚：派发本子会话的助手消息 id，故意不设 FK；孤儿行由 SessionDao.sweepOrphanChildren 扫除。
    @ColumnInfo(name = "origin_message_id") val originMessageId: String? = null,
    // 会话种类 MAIN / SUBAGENT；配置快照住 agent_config 表（scope = 'SESSION'），本表不再存 config。
    @ColumnInfo(name = "session_type") val sessionType: String = "MAIN",
    // 距根会话的层数：主会话 = 0，直接子代理 = 1。
    val depth: Int = 0,
    @ColumnInfo(name = "workspace_cwd") val workspaceCwd: String = "/workspace",
    @ColumnInfo(name = "workspace_binding_id") val workspaceBindingId: String = "",
)