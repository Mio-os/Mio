package com.mine.minechat.feature.preset

/** 预设列表项（仅头部字段，明细走详情页 getById）。 */
data class PresetListItem(
    val id: String,
    val name: String,
    val isDefault: Boolean,
)

/** 预设列表页状态。 */
data class PresetUiState(
    val presets: List<PresetListItem> = emptyList(),
)
