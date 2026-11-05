package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

// 助手 ↔ 全局世界书 多对多引用连接表：双 FK 级联删；sortOrder = 引用顺序（组装时按此序合并）。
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
