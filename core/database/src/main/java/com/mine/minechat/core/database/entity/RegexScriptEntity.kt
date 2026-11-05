package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 正则脚本实体，表 `regex_scripts`：三来源同表，用列区分——presetId 非 NULL = 预设内置、
// ownerAssistantId NULL = 全局、非 NULL = 助手私有（各自 FK 级联删）；scope 存 GLOBAL/SCOPED/PRESET。
@Entity(
    tableName = "regex_scripts",
    foreignKeys = [
        ForeignKey(
            entity = AssistantEntity::class,
            parentColumns = ["id"],
            childColumns = ["owner_assistant_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = PresetEntity::class,
            parentColumns = ["id"],
            childColumns = ["preset_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("owner_assistant_id"), Index("preset_id"), Index("group_id")],
)
data class RegexScriptEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "owner_assistant_id") val ownerAssistantId: String? = null,
    @ColumnInfo(name = "preset_id") val presetId: String? = null,
    // 归属的全局正则组（仅 scope=GLOBAL 时有值；无 FK，删组由仓库事务级联删脚本）。
    @ColumnInfo(name = "group_id") val groupId: String? = null,
    val scope: String = "GLOBAL",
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
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)
