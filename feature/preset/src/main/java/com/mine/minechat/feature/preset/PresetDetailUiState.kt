package com.mine.minechat.feature.preset

import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams

// 预设详情页草稿状态：改动驻内存，离开时一次性整组落库
data class PresetDetailUiState(
    val presetId: String = "",
    val name: String = "",
    val params: PresetModelParams = PresetModelParams(),
    // 全量条目（挂载在前 + 未挂载在后，entryIndex 已归一 0..n-1）
    val entries: List<PresetEntry> = emptyList(),
    // 内置正则条数（配置页签入口卡展示）
    val regexCount: Int = 0,
    val loaded: Boolean = false,
    val dirty: Boolean = false,
) {
    val mounted: List<PresetEntry> get() = entries.filter { it.mounted }
    val unmounted: List<PresetEntry> get() = entries.filterNot { it.mounted }
}
