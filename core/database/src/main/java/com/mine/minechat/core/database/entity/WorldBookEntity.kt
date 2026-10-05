package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 世界书头实体，表 `world_books`（归一化存储，见 design/功能/ST组装管线/方案.md §3.3）。
 *
 * [ownerAssistantId]：NULL = 全局共享库（助手经连接表 `assistant_world_book` 引用才生效）；
 * 非 NULL = 该助手私有（FK → assistant.id 级联删，随助手生灭、自动对其生效）。
 * [enabled] = 本书库级总开关（全局书停用 / 私有书整坨开关）；条目级开关见 `world_book_entries.enabled`。
 * 明细条目在 `world_book_entries`（[WorldBookEntryEntity]，FK 级联）。
 */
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
