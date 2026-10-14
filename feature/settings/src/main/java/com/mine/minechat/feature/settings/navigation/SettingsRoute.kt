package com.mine.minechat.feature.settings.navigation

import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.model.ThemeColorMode
import kotlinx.serialization.Serializable

// 设置**主页**路由（旧 SettingsRoute）2026-09-23 起不存在：setting 归 home 第二步后主页降为
// home 容器的一个页签（feature/home 的 HomeTab.Settings），**没有路由对象**——页签不是栈上的一页，
// 唯一入口 = home 底栏「设置」槽（抽屉齿轮已删）。
// 本文件自此只装设置家族**子页**路由，它们照旧是推出去的独立页。

/** 偏好设置 */
@Serializable
data object SettingsPreferencesRoute : NavKey

/** 偏好设置·视觉子页 */
@Serializable
data object PreferenceVisualRoute : NavKey

/** 偏好设置·渲染子页 */
@Serializable
data object PreferenceRenderRoute : NavKey

/** 偏好设置·交互子页 */
@Serializable
data object PreferenceInteractionRoute : NavKey

/** 偏好设置·展示子页 */
@Serializable
data object PreferenceDisplayRoute : NavKey

/** 偏好设置·功能子页 */
@Serializable
data object PreferenceFunctionRoute : NavKey

/** A2UI 试点（a2ui-spike 分支）：功能调试下的协议渲染隔离演示页 */
@Serializable
data object A2uiSpikeRoute : NavKey

/** 主题配置 */
@Serializable
data object SettingsThemeConfigRoute : NavKey

/** 字体配置 */
@Serializable
data object SettingsFontConfigRoute : NavKey

/** 创建/编辑自定义字体组；fontGroupId 为 null 表示新建，否则编辑指定 id 的自定义字体组 */
@Serializable
data class SettingsFontCreateRoute(val fontGroupId: String? = null) : NavKey

/**
 * 创建/编辑自定义主题。themeId 为 null 表示新建，[colorMode] 为新建弹窗选定的种子色数量；
 * 否则编辑指定 id 的自定义主题（色数/规范从已存主题回显，路由参数不生效）。
 */
@Serializable
data class SettingsThemeCreateRoute(
    val themeId: String? = null,
    val colorMode: ThemeColorMode = ThemeColorMode.One,
) : NavKey