package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

/**
 * 预设条目实体，表 `preset_entries`（对应 ST preset 的 prompts[] 仓库 + prompt_order[] 顺序）。
 *
 * 复合主键 (preset_id, entry_index)；FK → presets.id 级联删（删预设连带删其全部条目）。
 * FK 列 preset_id 是复合主键前导列，已被主键索引覆盖，无需另建索引。
 * [identifier] **既是 ST 侧业务键又是本表条目的身份**（编辑器 key / 定位）——原独立的 `id` 列 2026-10-07 已删（冗余副本）。
 * [entryIndex] = 在 prompt_order 里的位置；[mounted]=0 表示仓库里未挂载的块；[marker]=1 表示占位槽
 * （组装时从角色卡/世界书/活数据取内容，而非取 [content]）。[injectionTriggerJson] 存触发词数组（值对象）。
 */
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
