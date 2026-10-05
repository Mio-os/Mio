package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * 助手 ↔ 全局世界书 引用连接表，表 `assistant_world_book`（多对多，见 design/功能/ST组装管线/方案.md §3.3）。
 *
 * 只承载「助手引用了哪些**全局**世界书」；助手**私有**书靠 `world_books.owner_assistant_id` 直接归属，不走此表。
 * 复合主键 (assistant_id, world_book_id)；双 FK 级联：删助手 → 其引用行消失；删全局书 → 引用它的行消失（不留悬空 id）。
 * [sortOrder] = 引用顺序（组装时按此序合并全局书）。
 */
@Entity(
    tableName = "assistant_world_book",
    primaryKeys = ["assistant_id", "world_book_id"],
    foreignKeys = [
        ForeignKey(
            entity = AssistantEntity::class,
            parentColumns = ["id"],
            childColumns = ["assistant_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = WorldBookEntity::class,
            parentColumns = ["id"],
            childColumns = ["world_book_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("world_book_id")],
)
data class AssistantWorldBookEntity(
    @ColumnInfo(name = "assistant_id") val assistantId: String,
    @ColumnInfo(name = "world_book_id") val worldBookId: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
)
