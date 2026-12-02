package com.mine.mio.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 消息实体（自由组合线性槽位模型），表 `message`：
// - 同一楼（slot_id）所有版本共享 slot_order；时间线 = 各楼 is_selected=1 按 slot_order 升序拼接；
// - 完整正文唯一真相在 message_part，本表只留 preview（≤120 字预览，供历史/统计页零 JOIN 直读）；
// - 用量、生成统计与上下文预算收口到可空 stats_json（用户消息为 NULL，后续新增指标免表结构迁移）；
// - 复合索引左前缀均覆盖 session_id，不设冗余单列索引。
@Entity(
    tableName = "message",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["session_id", "is_selected", "slot_order"]),
        Index(value = ["session_id", "slot_id", "version_index"]),
        Index(value = ["session_id", "created_at"]),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    val role: String,
    @ColumnInfo(name = "slot_id") val slotId: String,
    @ColumnInfo(name = "slot_order") val slotOrder: Long = 0L,
    @ColumnInfo(name = "version_index") val versionIndex: Int = 0,
    @ColumnInfo(name = "is_selected") val isSelected: Boolean = true,
    // 截断短预览（≤120 字符），避免与 message_part 双份存正文。
    val preview: String = "",
    // 消息来源 kind（MessageSource 小写字面量；null = 旧行，回读侧回落 user）。
    @ColumnInfo(name = "source") val source: String? = null,
    // 回执交付边界（ReceiptPlacement 枚举字面量；null = 普通消息）。
    @ColumnInfo(name = "receipt_placement") val receiptPlacement: String? = null,
    @ColumnInfo(name = "model_id") val modelId: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "finished_at") val finishedAt: Long? = null,
    // 生成统计、用量与上下文预算 JSON（usage / lastUsage / stats / interrupted / contextBudget）；用户消息为 null。
    @ColumnInfo(name = "stats_json") val statsJson: String? = null,
)
