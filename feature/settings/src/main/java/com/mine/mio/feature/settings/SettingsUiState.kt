package com.mine.mio.feature.settings

import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.PageLayoutMode
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.core.model.SurfaceStyleMode
import com.mine.mio.core.model.ThemeSettings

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
    // 聊天背景外观偏好（多图切换 + 渐变 + 不透明度）
    val chatBackground: ChatBackgroundSettings = ChatBackgroundSettings(),
    // 特效与布局：头像涌动 + 消息过渡动画 + 界面风格骨相 + 表面材质包 + 侧边栏模式 + 导航模式
    val avatarSurge: Boolean = true,
    val messageAnimation: Boolean = true,
    val styleKitId: String = EffectSettings.DEFAULT_STYLE_KIT_ID,
    val surfacePackId: String = SurfacePackRecipes.DEFAULT_ID,
    val customSurfacePacks: List<SurfacePackRecipe> = emptyList(),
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
    val pinUserMessage: Boolean = false,
    val haptic: Boolean = false,
    val navButton: Boolean = false,
    val restoreLastSession: Boolean = true,
    val liveUpdateNotification: Boolean = true,
    val userAvatar: Boolean = false,
    val messageBubble: Boolean = true,
    val assistantHeader: AssistantHeaderDisplay = AssistantHeaderDisplay.Assistant,
    val dateTime: Boolean = true,
    val tokenStats: Boolean = true,
    val httpBody: Boolean = false,
    // 当前连接节点的动态能力显隐（本机与缺省 capabilities 全开；远端按 Server 宣告能力裁切）
    val showKnowledge: Boolean = true,
    val showSkills: Boolean = true,
    val showMemory: Boolean = true,
    val showAutomation: Boolean = true,
    val showWorkEnv: Boolean = true,
)