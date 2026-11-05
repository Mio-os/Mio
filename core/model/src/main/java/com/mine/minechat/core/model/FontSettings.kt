package com.mine.minechat.core.model

// 字体设置聚合：选中字体组 id + 自定义字体组 + 字号/字重，供 chat 正文渲染解析 FontFamily
data class FontSettings(
    // 选中的字体组 id（预设或自定义），默认「系统默认」
    val fontGroupId: String = DEFAULT_FONT_GROUP_ID,
    // 自定义字体组列表（英文槽 + 中文槽各导入一个字体文件）
    val customFontGroups: List<CustomFontGroup> = emptyList(),
    // 消息正文字号（sp），默认 16，范围 [MIN_FONT_SIZE, MAX_FONT_SIZE]
    val fontSize: Int = DEFAULT_FONT_SIZE,
    // 消息正文字重（CSS 编号 100~900），默认 400，取值 ∈ [FONT_WEIGHTS]
    val fontWeight: Int = DEFAULT_FONT_WEIGHT,
) {
    companion object {
        // 默认字体组 id，对应 designsystem PresetFontGroups 首个（系统默认）
        const val DEFAULT_FONT_GROUP_ID = "default"

        const val MIN_FONT_SIZE = 10
        const val MAX_FONT_SIZE = 32
        const val DEFAULT_FONT_SIZE = 16

        // 默认字重：常规
        const val DEFAULT_FONT_WEIGHT = 400

        // 可选字重档位（100~900），UI 侧按此顺序展示中文叫法
        val FONT_WEIGHTS = listOf(100, 200, 300, 400, 500, 600, 700, 800, 900)
    }
}