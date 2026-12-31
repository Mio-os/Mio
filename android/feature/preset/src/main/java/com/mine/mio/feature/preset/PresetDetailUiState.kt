package com.mine.mio.feature.preset

import com.mine.mio.core.model.PresetEntry

// 预设详情页草稿状态：改动驻内存，离开时一次性整组落库。
data class PresetDetailUiState(
    val presetId: String = "",
    val name: String = "",
    val entries: List<PresetEntry> = emptyList(),
    val squashSystemMessages: Boolean = false,
    val loaded: Boolean = false,
    val dirty: Boolean = false,
    val errorMessage: String? = null,
) {
    val mounted: List<PresetEntry> get() = entries.filter { it.mounted }
    val unmounted: List<PresetEntry> get() = entries.filterNot { it.mounted }
}
