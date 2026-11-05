package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

// 预设头实体，表 `presets`：采样参数包存 modelParamsJson；prompt_order 明细在 preset_entries（FK 级联）。
// assistant.preset_id 软引用本表，悬空时该助手退化成原生简单路线，不回落默认预设。
@Entity(tableName = "presets")
data class PresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "model_params_json") val modelParamsJson: String = "{}",
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)
