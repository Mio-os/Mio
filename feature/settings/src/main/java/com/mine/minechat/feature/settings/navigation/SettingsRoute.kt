package com.mine.minechat.feature.settings.navigation

import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.model.ThemeColorMode
import kotlinx.serialization.Serializable

// 设置家族子页路由（主页是 home 容器的页签，无路由对象）

@Serializable
data object MediaSettingsRoute : NavKey

// 偏好设置
@Serializable
data object SettingsPreferencesRoute : NavKey

// 偏好设置·外观子页
@Serializable
data object PreferenceVisualRoute : NavKey

// 偏好设置·聊天子页
@Serializable
data object PreferenceChatRoute : NavKey

// 偏好设置·布局子页
@Serializable
data object PreferenceLayoutRoute : NavKey

// 偏好设置·通用子页
@Serializable
data object PreferenceGeneralRoute : NavKey

// 偏好设置·调试子页
@Serializable
data object PreferenceDebugRoute : NavKey

// 主题配置
@Serializable
data object SettingsThemeConfigRoute : NavKey

// 字体配置
@Serializable
data object SettingsFontConfigRoute : NavKey

// 创建/编辑自定义字体组；fontGroupId 为 null 表示新建
@Serializable
data class SettingsFontCreateRoute(val fontGroupId: String? = null) : NavKey

// 创建/编辑自定义主题；themeId 为 null 表示新建，colorMode 为新建选定的种子色数量
@Serializable
data class SettingsThemeCreateRoute(
    val themeId: String? = null,
    val colorMode: ThemeColorMode = ThemeColorMode.One,
) : NavKey
@Serializable
data object ModelServicesRoute : NavKey

@Serializable
data object AssistantConfigRoute : NavKey

@Serializable
data object ExecutionRoute : NavKey

@Serializable
data class KnowledgeMemoryRoute(val initialTab: Int = 0) : NavKey
