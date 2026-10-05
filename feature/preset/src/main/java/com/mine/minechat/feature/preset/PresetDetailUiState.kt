package com.mine.minechat.feature.preset

import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams

/**
 * 预设详情页草稿状态（对齐 MR PresetDetailVM：全部改动先驻内存，
 * 离开路径统一 saveIfDirty 一次性 upsert 整组聚合）。
 * entries 直接持领域对象——保存即整组回写，无需明细子表二次取数。
 */
data class PresetDetailUiState(
    val presetId: String = "",
    val name: String = "",
    val isDefault: Boolean = false,
    val params: PresetModelParams = PresetModelParams(),
    /** 全量条目（挂载在前 + 未挂载在后，entryIndex 已归一 0..n-1）。 */
    val entries: List<PresetEntry> = emptyList(),
    /** 内置正则条数（配置页签入口卡展示；独立表 Flow 计数，随正则页增删实时变）。 */
    val regexCount: Int = 0,
    val loaded: Boolean = false,
    val dirty: Boolean = false,
) {
    val mounted: List<PresetEntry> get() = entries.filter { it.mounted }
    val unmounted: List<PresetEntry> get() = entries.filterNot { it.mounted }
}
