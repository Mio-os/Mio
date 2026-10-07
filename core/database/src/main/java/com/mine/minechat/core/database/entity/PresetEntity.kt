package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 预设头实体，表 `presets`（归一化存储，见 design/功能/ST组装管线/方案.md §3.3）。
 *
 * 采样 + format + utility 参数包整体存 [modelParamsJson]（值对象，对应 domain `PresetModelParams`，一次性读写）；
 * prompt_order 明细条目在 `preset_entries`（[PresetEntryEntity]，FK 级联）。
 * 软引用：`assistant.preset_id` 指向本表 [id]（无 FK）——**悬空时该助手退化成原生简单路线**
 * （自 2026-09-23 起不再回落默认预设，见 st-boundary.md §路线分叉），不靠本表兜底。
 *
 * ⚠ 原 `is_default` 列已于 2026-10-07 删除：它**恒 0、无任何写入方**（`DefaultPresetFactory` 标 `true`
 * 但保存路径 `.copy(isDefault = false)`），唯二读它的列表徽标与「默认预设不可删」门**永不触发**；
 * 且「内置默认预设」概念已随 2026-09-23 取消默认回落一并退场。真要重启该功能 = 补列 + 补写入方（新功能）。
 */
@Entity(tableName = "presets")
data class PresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "model_params_json") val modelParamsJson: String = "{}",
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)
