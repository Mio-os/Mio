package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 正则脚本实体，表 `regex_scripts`（归一化存储，三来源同表，见 design/功能/ST组装管线/方案.md §3.3/§3.5）。
 *
 * 三来源用列区分：
 *  - 预设内置：[presetId] 非 NULL（FK → presets.id 级联删）+ [scope]=PRESET；
 *  - 全局：[ownerAssistantId]=NULL + [scope]=GLOBAL（助手经连接表 `assistant_regex_script` 引用；
 *    归属全局正则组走 [groupId]，组概念仅全局级有）；
 *  - 助手级：[ownerAssistantId] 非 NULL（FK → assistant.id 级联删，随助手生灭）+ [scope]=SCOPED。
 *
 * [groupId] 不声明 FK（SQLite ALTER TABLE 加列无法补 FK；删组的级联删脚本由仓库层事务保证）。
 * [scope] 存枚举名字符串（GLOBAL/SCOPED/PRESET）；[placementJson] 存生效位置整数数组（值对象）；
 * [trimStringsJson] 存裁剪串数组；[disabled] 脚本级开关；[markdownOnly]/[promptOnly] 构成 ephemerality 四象限。
 */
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
    /** 归属的全局正则组（仅 scope=GLOBAL 时有值；删组时由仓库事务级联删脚本）。 */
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
