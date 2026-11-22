package com.mine.minechat.core.model

// 主题设置聚合（颜色模式+主题选择+动态颜色），供设置页读写、MainActivity 产出 ColorScheme
data class ThemeSettings(
    val colorMode: ColorMode = ColorMode.System,
    // 选中的主题 id（预设或自定义），默认 Claude
    val themeId: String = DEFAULT_THEME_ID,
    // 动态颜色（Material You 从壁纸取色），仅 Android 12+ 生效
    val dynamicColor: Boolean = false,
    // 用户创建的自定义主题列表，themeId 可指向其中某个
    val customThemes: List<CustomTheme> = emptyList(),
) {
    companion object {
        // 默认主题 id，对应 app 端 ClaudePreset（Claude）
        const val DEFAULT_THEME_ID = "claude"
    }
}