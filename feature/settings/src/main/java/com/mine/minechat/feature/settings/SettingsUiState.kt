package com.mine.minechat.feature.settings

import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.FontSettings
import com.mine.minechat.core.model.PageLayoutMode
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.SurfaceStyleMode
import com.mine.minechat.core.model.ThemeSettings

// 设置页 UI 状态：颜色模式、主题、字体、动效与各偏好开关
data class SettingsUiState(
    val colorMode: ColorMode = ColorMode.System,
    val themeId: String = ThemeSettings.DEFAULT_THEME_ID,
    val dynamicColor: Boolean = false,
    val customThemes: List<CustomTheme> = emptyList(),
    // 字体：选中字体组 id + 自定义字体组列表 + 正文字号 + 正文字重
    val fontGroupId: String = FontSettings.DEFAULT_FONT_GROUP_ID,
    val customFontGroups: List<CustomFontGroup> = emptyList(),
    val fontSize: Int = FontSettings.DEFAULT_FONT_SIZE,
    val fontWeight: Int = FontSettings.DEFAULT_FONT_WEIGHT,
    // 特效与布局：头像涌动 + 消息过渡动画 + 页面材质 + 侧边栏模式 + 导航模式
    val avatarSurge: Boolean = true,
    val messageAnimation: Boolean = true,
    val surfaceStyleMode: SurfaceStyleMode = SurfaceStyleMode.Texture,
    val sidebarMode: SidebarMode = SidebarMode.Overlay,
    val pageLayoutMode: PageLayoutMode = PageLayoutMode.Simple,
    // 滚动回弹（默认关 = 硬边界）
    val scrollBounce: Boolean = false,
    // 偏好开关（渲染 / 交互 / 展示 / 功能）
    val markdown: Boolean = true,
    val latex: Boolean = true,
    val mermaid: Boolean = false,
    val html: Boolean = false,
    val autoScroll: Boolean = true,
    val haptic: Boolean = false,
    val navButton: Boolean = false,
    val restoreLastSession: Boolean = true,
    val userAvatar: Boolean = false,
    val messageBubble: Boolean = true,
    val assistantHeader: AssistantHeaderDisplay = AssistantHeaderDisplay.Assistant,
    val dateTime: Boolean = true,
    val tokenStats: Boolean = true,
    val httpBody: Boolean = false,
)