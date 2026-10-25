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
    /** 直接父会话 id：主会话通常 null，子会话非 null；主/子种类由 [sessionType] 显式标记，不再以本列判型。 */
    @ColumnInfo(name = "parent_session_id") val parentSessionId: String? = null,
    /**
     * 出生锚（v36，行随消息存亡）：派发本子会话的那条助手消息 id。**故意不设 FK**——
     * 消息删除不被它挡住，孤儿行由 `SessionDao.sweepOrphanChildren` 在删后/启动时扫除。
     */
    @ColumnInfo(name = "origin_message_id") val originMessageId: String? = null,
    /**
     * 会话配置快照 JSON（v38，#47）：**创建瞬间定型**（首落库读助手当时值整包冻结，助手此后改不回溯）；
     * 生成组装只读本列，零引用链。null = 新聊天未落库态（懒播种，还没有自己的行）。
     * 旧 `prompt_mode` 列同批收编退役（键 = config.promptMode）。
     */
    @ColumnInfo(name = "config") val config: String? = null,
    /** 会话种类（v39）：`MAIN` / `SUBAGENT`；显式列，不从 id 前缀或 parent 是否为空推断。 */
    @ColumnInfo(name = "session_type") val sessionType: String = "MAIN",
    /** 距根会话的层数（v39）：主会话 = 0，直接子代理 = 1，孙代 = 2……。 */
    val depth: Int = 0,
)