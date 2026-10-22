package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 会话实体，表 `session`。
 * 属于某助手（CASCADE：删助手连带删其全部会话）；`model_id` 可切换当前模型（软引用，无 FK，删模型不清会话）。
 */
@Entity(
    tableName = "session",
    foreignKeys = [
        ForeignKey(
            entity = AssistantEntity::class,
            parentColumns = ["id"],
            childColumns = ["assistant_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("assistant_id"), Index("parent_session_id")],
)
data class SessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "assistant_id") val assistantId: String,
    val title: String,
    @ColumnInfo(name = "model_id") val modelId: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
    val pinned: Boolean = false,
    /** 父会话 id（真会话化 2026-10-22）：null = 正常会话；非 null = 子代理会话（侧边栏排除、面板按此查询）。 */
    @ColumnInfo(name = "parent_session_id") val parentSessionId: String? = null,
    /**
     * 出生锚（v36，行随消息存亡）：派发本子会话的那条助手消息 id。**故意不设 FK**——
     * 消息删除不被它挡住，孤儿行由 `SessionDao.sweepOrphanChildren` 在删后/启动时扫除。
     */
    @ColumnInfo(name = "origin_message_id") val originMessageId: String? = null,
    /**
     * 会话级注入模式覆盖（v37）：null = 未覆盖（继承助手 `assistant.prompt_mode`）；
     * 非 null = 本会话自走一条路线（SIMPLE/PRESET，值域见 core:model `PromptMode`）。
     */
    @ColumnInfo(name = "prompt_mode") val promptMode: String? = null,
)