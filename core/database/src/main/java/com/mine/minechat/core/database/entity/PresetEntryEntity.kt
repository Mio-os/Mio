package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

// 预设条目实体，表 `preset_entries`（ST preset 的 prompts[] 仓库 + prompt_order[] 顺序）。
// 复合主键 (preset_id, entry_index)，FK 随预设级联删；identifier 即条目身份（编辑器 key）。
@Entity(
    tableName = "preset_entries",
    primaryKeys = ["preset_id", "entry_index"],
    foreignKeys = [
        ForeignKey(
            entity = PresetEntity::class,
            parentColumns = ["id"],
            childColumns = ["preset_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PresetEntryEntity(
    @ColumnInfo(name = "preset_id") val presetId: String,
    @ColumnInfo(name = "entry_index") val entryIndex: Int,
    val identifier: String,
    val name: String = "",
    val enabled: Boolean = true,
    val role: String = "system",
    val content: String = "",
    @ColumnInfo(name = "injection_position") val injectionPosition: Int? = null,
    @ColumnInfo(name = "injection_depth") val injectionDepth: Int? = null,
    @ColumnInfo(name = "injection_order") val injectionOrder: Int? = null,
    @ColumnInfo(name = "system_prompt") val systemPrompt: Boolean = false,
    val marker: Boolean = false,
    @ColumnInfo(name = "forbid_overrides") val forbidOverrides: Boolean = false,
    @ColumnInfo(name = "injection_trigger_json") val injectionTriggerJson: String = "[]",
    val mounted: Boolean = true,
)
