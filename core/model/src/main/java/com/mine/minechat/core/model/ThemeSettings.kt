package com.mine.minechat.core.model

/**
 * 主题相关个性化设置的聚合：颜色模式 + 主题选择 + 动态颜色。
 * 由 app 的设置页读写、data 层持久化；MainActivity 据此产出实际 ColorScheme。
 */
data class ThemeSettings(
    val colorMode: ColorMode = ColorMode.System,
    /** 选中的主题 id（预设或自定义），默认品牌蓝 */
    val themeId: String = DEFAULT_THEME_ID,
    /** 动态颜色（Material You 从壁纸取色），仅 Android 12+（API S）生效 */
    val dynamicColor: Boolean = false,
    /** 用户创建的自定义主题（按创建顺序持久化，themeId 可指向其中某个） */
    val customThemes: List<CustomTheme> = emptyList(),
) {
    companion object {
        /** 默认主题 id，对应 app 端 BrandPreset（品牌蓝） */
        const val DEFAULT_THEME_ID = "brand"
    }
}