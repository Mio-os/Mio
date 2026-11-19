package com.mine.minechat.feature.settings

import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.FontSettings
import com.mine.minechat.core.model.NavBarMode
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.ThemeSettings

// 设置页 UI 状态：颜色模式、主题、字体、动效、布局与各偏好开关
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
    // 特效：头像涌动 + 消息过渡动画 + 毛玻璃 + 侧边栏模式
    val avatarSurge: Boolean = true,
    val messageAnimation: Boolean = true,
    val glassBlur: Boolean = false,
    val navBarMode: NavBarMode = NavBarMode.Normal,
    val sidebarMode: SidebarMode = SidebarMode.Overlay,
    // 滚动回弹（默认关 = 硬边界）
    val scrollBounce: Boolean = false,
    // 布局：顶栏布局（简洁 = 悬浮圆按钮 / 普通 = 标题顶栏）
    val chatHeaderStyle: ChatHeaderStyle = ChatHeaderStyle.Simple,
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
    val foldThinking: Boolean = true,
    val httpBody: Boolean = false,
)