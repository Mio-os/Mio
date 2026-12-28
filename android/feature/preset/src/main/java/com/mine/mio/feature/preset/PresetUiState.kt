package com.mine.mio.feature.preset

import com.mine.mio.core.model.TavernPreset

// 预设列表项（仅头部字段，明细走详情页 getById）
data class PresetListItem(
    val id: String,
    val name: String,
)

// 预设列表页状态。
// fullPresets = 全量对象（2026-11-10）：行点击携整预设送详情页做首帧兜底快照。
data class PresetUiState(
    val presets: List<PresetListItem> = emptyList(),
    val fullPresets: List<TavernPreset> = emptyList(),
    val loaded: Boolean = true,
)
