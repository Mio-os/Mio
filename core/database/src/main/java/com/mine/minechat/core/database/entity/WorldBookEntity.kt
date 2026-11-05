package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 世界书头实体，表 `world_books`：owner_assistant_id 为 NULL = 全局共享库，非 NULL = 该助手私有（随助手级联删）。
// enabled = 本书总开关；明细条目在 world_book_entries。
@Entity(
    tableName = "world_books",
    foreignKeys = [
        ForeignKey(
            entity = AssistantEntity::class,
            parentColumns = ["id"],
            childColumns = ["owner_assistant_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("owner_assistant_id")],
)
data class WorldBookEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "owner_assistant_id") val ownerAssistantId: String? = null,
    val enabled: Boolean = true,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)
