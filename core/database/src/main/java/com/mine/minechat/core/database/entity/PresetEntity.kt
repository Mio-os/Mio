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
 * ⚠ [isDefault]（列 `is_default`）**无任何写入方**：`DefaultPresetFactory` 造的默认预设标 `true`，
 * 但 `PresetViewModel` 保存前 `.copy(isDefault = false)` ⇒ 落库恒 `false`（列定义 `INTEGER NOT NULL DEFAULT 0`，
 * 故恒 0 而非 null）。字段保留是因为列表徽标（`PresetListContent`）与「默认预设不可删」门（`PresetDialogs`）
 * 在读它；真要启用「内置默认预设」需补写入方 —— 那是新功能，不是还债。
 * 原先 DAO 上那条 `WHERE is_default = 1` 的查询已于 2026-09-26（性能债务 #14）删除：它三级零调用者。
 */
@Entity(tableName = "presets")
data class PresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "is_default") val isDefault: Boolean = false,
    @ColumnInfo(name = "model_params_json") val modelParamsJson: String = "{}",
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)
