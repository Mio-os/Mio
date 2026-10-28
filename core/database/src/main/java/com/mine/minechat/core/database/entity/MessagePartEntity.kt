package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 消息富内容分片（思考 / 工具 / 正文 / 附件 / **压缩摘要**），表 `message_part`。
 * 对齐 domain `ChatMessagePart`：按 `part_index` 存原始顺序，读回保序；正文仍冗余存 `message.content` 供兜底。
 *
 * `type` 是 TEXT 自由字面量（schema 不约束取值域），已知取值见 `MessagePartType`；
 * 新增取值**不改 schema**，但必须同步 `MessagePartTypeContractTest` —— 那是「旧版 APK 回读会静默丢分片」的唯一护栏。
 */
@Entity(
    tableName = "message_part",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("message_id")],
)
data class MessagePartEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "message_id") val messageId: String,
    val type: String,
    @ColumnInfo(name = "part_index") val index: Int = 0,
    val content: String,
    @ColumnInfo(name = "name") val name: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long? = null,
    @ColumnInfo(name = "finished_at") val finishedAt: Long? = null,
    @ColumnInfo(name = "arguments") val arguments: String? = null,
    /** 仅 `type = "summary"` 有值：被折叠区间的首条消息 id（其余 type 恒 null）。 */
    @ColumnInfo(name = "folded_from_id") val foldedFromId: String? = null,
    /** 仅 `type = "summary"` 有值：被折叠区间的末条消息 id（其余 type 恒 null）。 */
    @ColumnInfo(name = "folded_to_id") val foldedToId: String? = null,
    /**
     * 仅 `type = "tool"` 有值：**服务商原样的调用 id**（`call_xxx` / `toolu_xxx`），供跨任务原样回传时配对
     * `tool_use ↔ tool_result`（2026-10-28 结构化历史，B 轮补列）。空 = 老行或未回报，回读侧按消息 id 派生。
     */
    @ColumnInfo(name = "tool_call_id") val toolCallId: String? = null,
    /**
     * 仅 `type = "thinking"` 有值：Claude 思考块的**加密签名**（`signature_delta` 原样串）。
     * 缺了它，历史 thinking 块无法回传（Claude 硬校验，2026-10-28 结构化历史，B 轮补列）。
     */
    @ColumnInfo(name = "signature") val signature: String? = null,
)