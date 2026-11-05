package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

// 世界书条目实体，表 `world_book_entries`（对应 ST World Info 单条 entry），复合主键，FK 随书级联删。
@Entity(
    tableName = "world_book_entries",
    primaryKeys = ["world_book_id", "entry_id"],
    foreignKeys = [
        ForeignKey(
            entity = WorldBookEntity::class,
            parentColumns = ["id"],
            childColumns = ["world_book_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class WorldBookEntryEntity(
    @ColumnInfo(name = "world_book_id") val worldBookId: String,
    @ColumnInfo(name = "entry_id") val entryId: String,
    val title: String = "",
    @ColumnInfo(name = "keys_json") val keysJson: String = "[]",
    @ColumnInfo(name = "keysecondary_json") val keysecondaryJson: String = "[]",
    val content: String = "",
    val enabled: Boolean = true,
    val constant: Boolean = false,
    val selective: Boolean = false,
    @ColumnInfo(name = "selective_logic") val selectiveLogic: Int = 0,
    val position: Int = 1,
    val depth: Int = 4,
    val role: Int = 0,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 100,
    val probability: Int = 100,
    @ColumnInfo(name = "use_probability") val useProbability: Boolean = false,
    @ColumnInfo(name = "case_sensitive") val caseSensitive: Boolean = false,
    @ColumnInfo(name = "match_whole_words") val matchWholeWords: Boolean = false,
)
