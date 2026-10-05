package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

/**
 * 世界书条目实体，表 `world_book_entries`（对应 ST World Info 单条 entry）。
 *
 * 复合主键 (world_book_id, entry_id)；FK → world_books.id 级联删（删书连带删其全部条目）。
 * FK 列 world_book_id 是复合主键前导列，已被主键索引覆盖，无需另建索引。
 * [keysJson] / [keysecondaryJson] 存主/副关键词数组（值对象）；[position] 0-7 八位注入点（见 domain `WorldInfoPosition`）；
 * [sortOrder] = ST 的 order（排序键，降序 sort + unshift，见方案.md §5 坑点 1）；[selectiveLogic] 0-3 副关键词逻辑。
 * [caseSensitive] / [matchWholeWords] = ST matchKeys 条目级匹配选项（extensions.case_sensitive / match_whole_words，v18 增列）。
 */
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
