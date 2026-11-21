package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "regex_scripts",
    foreignKeys = [
        ForeignKey(entity = PresetEntity::class, parentColumns = ["id"], childColumns = ["preset_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = RegexGroupEntity::class, parentColumns = ["id"], childColumns = ["group_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["group_id", "sort_order"]), Index(value = ["preset_id", "sort_order"])],
)
data class RegexScriptEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "group_id") val groupId: String?,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "find_regex") val findRegex: String,
    @ColumnInfo(name = "replace_string") val replaceString: String = "",
    @ColumnInfo(name = "trim_strings_json") val trimStringsJson: String = "[]",
    @ColumnInfo(name = "placement_json") val placementJson: String = "[]",
    val disabled: Boolean = false,
    @ColumnInfo(name = "markdown_only") val markdownOnly: Boolean = false,
    @ColumnInfo(name = "prompt_only") val promptOnly: Boolean = false,
    @ColumnInfo(name = "substitute_regex") val substituteRegex: Boolean = false,
    @ColumnInfo(name = "run_on_edit") val runOnEdit: Boolean = true,
    @ColumnInfo(name = "min_depth") val minDepth: Int? = null,
    @ColumnInfo(name = "max_depth") val maxDepth: Int? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "preset_id") val presetId: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)
