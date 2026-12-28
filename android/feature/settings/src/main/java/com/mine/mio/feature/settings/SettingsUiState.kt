package com.mine.mio.feature.settings

import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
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
    // 聊天背景外观偏好（多图切换 + 渐变 + 不透明度 + 跟随云端节点）
    val chatBackground: ChatBackgroundSettings = ChatBackgroundSettings(),
    // 当前所连节点的云端背景配置与横/竖双槽缓存
    val nodeBackground: NodeBackground = NodeBackground(),
    val nodeBackgroundError: String? = null,
    // 特效与外观架构：头像涌动 + 消息过渡动画 + UI 风格骨相 + 当前风格生效材质 + 侧边栏模式
    val avatarSurge: Boolean = true,
    val messageAnimation: Boolean = false,
    val styleKitId: String = EffectSettings.DEFAULT_STYLE_KIT_ID,
    val styleTuningByStyleKit: Map<String, Map<String, StyleTuningValue>> = emptyMap(),
    val activeSurfaceRecipe: SurfacePackRecipe = SurfacePackRecipes.defaultForStyleKit(EffectSettings.DEFAULT_STYLE_KIT_ID),
    val isSurfaceCustomized: Boolean = false,
    val sidebarMode: SidebarMode = SidebarMode.Overlay,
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
    val showNodeSecurity: Boolean = false,
)