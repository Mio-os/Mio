package com.mine.minechat.feature.preset

/**
 * 预设条目编辑器草稿状态（对齐 MR PresetEntryDetailScreen：草稿驻页面、
 * 返回即无条件落库）。深度/顺序为文本草稿——空值回落显示默认「4」/「100」，
 * 保存时 toIntOrNull（对齐 MR）。
 *
 * 触发器（injectionTrigger）与禁止覆盖（forbidOverrides）不进草稿：管线不消费、
 * UI 不露出（ST 参考面仅提示词拼装逻辑），保存时原值透传，仅供导入导出往返保真。
 */
data class PresetEntryUiState(
    val loaded: Boolean = false,
    val exists: Boolean = true,
    val presetId: String = "",
    /** 归一化顺序位（条目在整组聚合中的定位键，保存按此找目标条目）。 */
    val entryIndex: Int = -1,
    val identifier: String = "",
    /** 标记条目只读：全字段禁用 + 顶部横幅（对齐 MR）。 */
    val marker: Boolean = false,
    val name: String = "",
    val content: String = "",
    val role: String = "system",
    val injectionPosition: Int = 0,
    val injectionDepthText: String = "4",
    val injectionOrderText: String = "100",
)
