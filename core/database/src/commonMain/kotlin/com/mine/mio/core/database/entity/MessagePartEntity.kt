package com.mine.mio.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 消息富内容分片（思考/工具/正文/附件/压缩摘要），表 `message_part`：按 part_index 保序。
// type 是 TEXT 自由字面量，新增取值不改 schema，但须同步 MessagePartTypeContractTest 护栏。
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
    indices = [
        Index(value = ["message_id", "part_index"]),
        Index("type"),
    ],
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
    // 仅 type="summary" 有值：被折叠区间的首条消息 id。
    @ColumnInfo(name = "folded_from_id") val foldedFromId: String? = null,
    // 仅 type="summary" 有值：被折叠区间的末条消息 id。
    @ColumnInfo(name = "folded_to_id") val foldedToId: String? = null,
    // 仅 type="tool" 有值：服务商原样调用 id，供跨任务回传时配对 tool_use ↔ tool_result。
    @ColumnInfo(name = "tool_call_id") val toolCallId: String? = null,
    // 仅 type="thinking" 有值：Claude 思考块加密签名，缺了历史 thinking 块无法回传。
    @ColumnInfo(name = "signature") val signature: String? = null,
) {
    companion object {
        // 回执交付边界是聊天展示元数据，全文检索与正文统计应跳过。
        const val RECEIPT_PLACEMENT = "receipt_placement"
        const val CONTEXT_BUDGET = "context_budget"
    }
}
