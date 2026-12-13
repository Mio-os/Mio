package com.mine.mio.feature.settings.navigation

import androidx.navigation3.runtime.NavKey
import com.mine.mio.core.model.ThemeColorMode
import kotlinx.serialization.Serializable

// 设置家族子页路由（主页是 home 容器的页签，无路由对象）

@Serializable
data object MediaSettingsRoute : NavKey

@Serializable
data object ServerNodesRoute : NavKey

// 全局权限管理
@Serializable
data object PermissionsRoute : NavKey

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

/** 主题配置 */
@Serializable
data object SettingsThemeConfigRoute : NavKey

/** 聊天背景配置（偏好·外观） */
@Serializable
data object SettingsBackgroundRoute : NavKey

// 字体配置
@Serializable
data object SettingsFontConfigRoute : NavKey

// 创建/编辑自定义字体组；fontGroupId 为 null 表示新建
@Serializable
data class SettingsFontCreateRoute(val fontGroupId: String? = null) : NavKey

@Serializable
data class SettingsThemeCreateRoute(val colorMode: ThemeColorMode) : NavKey

@Serializable
data class SettingsThemeEditRoute(val themeId: String) : NavKey

/** 表面材质包管理（内置 3 包 + 自定义材质包列表） */
@Serializable
data object SettingsSurfacePackConfigRoute : NavKey

/** 新建 / 复制改版 / 编辑自定义材质包；packId 非空为编辑已有包，templateId 非空为复制模板新建 */
@Serializable
data class SettingsSurfacePackEditRoute(
    val packId: String? = null,
    val templateId: String? = null,
) : NavKey
