package com.mine.mio.feature.preset

// 预设条目编辑器草稿状态：草稿驻页面，返回即落库；深度/顺序为文本草稿
data class PresetEntryUiState(
    val loaded: Boolean = false,
    val exists: Boolean = true,
    val presetId: String = "",
    // 归一化顺序位：条目在整组聚合中的定位键
    val entryIndex: Int = -1,
    val identifier: String = "",
    // 标记条目只读：全字段禁用 + 顶部横幅
    val marker: Boolean = false,
    val name: String = "",
    val content: String = "",
    val role: String = "system",
    val injectionPosition: Int = 0,
    val injectionDepthText: String = "4",
    val injectionOrderText: String = "100",
    val errorMessage: String? = null,
)
