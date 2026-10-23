package com.mine.minechat.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.settings.PreferenceChatScreen
import com.mine.minechat.feature.settings.PreferenceDebugScreen
import com.mine.minechat.feature.settings.PreferenceGeneralScreen
import com.mine.minechat.feature.settings.PreferenceLayoutScreen
import com.mine.minechat.feature.settings.PreferenceVisualScreen
import com.mine.minechat.feature.settings.SettingsFontConfigScreen
import com.mine.minechat.feature.settings.SettingsFontCreateScreen
import com.mine.minechat.feature.settings.SettingsPreferencesScreen
import com.mine.minechat.feature.settings.SettingsThemeConfigScreen
import com.mine.minechat.feature.settings.SettingsThemeCreateScreen
import com.mine.minechat.feature.settings.navigation.PreferenceChatRoute
import com.mine.minechat.feature.settings.navigation.PreferenceDebugRoute
import com.mine.minechat.feature.settings.navigation.PreferenceGeneralRoute
import com.mine.minechat.feature.settings.navigation.PreferenceLayoutRoute
import com.mine.minechat.feature.settings.navigation.PreferenceVisualRoute
import com.mine.minechat.feature.settings.navigation.SettingsFontConfigRoute
import com.mine.minechat.feature.settings.navigation.SettingsFontCreateRoute
import com.mine.minechat.feature.settings.navigation.SettingsPreferencesRoute
import com.mine.minechat.feature.settings.navigation.SettingsThemeConfigRoute
import com.mine.minechat.feature.settings.navigation.SettingsThemeCreateRoute

/**
 * 偏好设置域 entry 装配（2026-10-24 自 [settingsEntries] 拆出——新增「布局」子页后母文件撞
 * 单 .kt 300 行硬门；拆分模式同 assistantEntries / tavernEntries 的「按域分文件」）：
 * 偏好首页 + 五子页（外观 / 聊天 / **布局** / 通用 / 调试）+ 主题配置与新建 + 字体配置与新建。
 *
 * 五子页的语义分区（2026-10-24）：外观 = 全局视觉；聊天 = 消息与会话；
 * 布局 = 页面形态（主页面顶栏布局等）；通用 = 应用行为；调试 = 调试向开关。
 */
internal fun EntryProviderScope<NavKey>.preferenceEntries(backStack: NavBackStack<NavKey>) {
    entry<SettingsPreferencesRoute> {
        SettingsPreferencesScreen(
            onBack = { backStack.removeLastOrNull() },
            onVisualClick = { backStack.add(PreferenceVisualRoute) },
            onChatClick = { backStack.add(PreferenceChatRoute) },
            onLayoutClick = { backStack.add(PreferenceLayoutRoute) },
            onGeneralClick = { backStack.add(PreferenceGeneralRoute) },
            onDebugClick = { backStack.add(PreferenceDebugRoute) },
        )
    }
    entry<PreferenceVisualRoute> {
        PreferenceVisualScreen(
            onBack = { backStack.removeLastOrNull() },
            onThemeConfigClick = { backStack.add(SettingsThemeConfigRoute) },
            onFontConfigClick = { backStack.add(SettingsFontConfigRoute) },
        )
    }
    entry<PreferenceChatRoute> {
        PreferenceChatScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<PreferenceLayoutRoute> {
        PreferenceLayoutScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<PreferenceGeneralRoute> {
        PreferenceGeneralScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<PreferenceDebugRoute> {
        PreferenceDebugScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<SettingsThemeConfigRoute> {
        SettingsThemeConfigScreen(
            onBack = { backStack.removeLastOrNull() },
            onCreateClick = { mode -> backStack.add(SettingsThemeCreateRoute(colorMode = mode)) },
            onEditClick = { id -> backStack.add(SettingsThemeCreateRoute(themeId = id)) },
        )
    }
    entry<SettingsThemeCreateRoute> { key ->
        SettingsThemeCreateScreen(
            themeId = key.themeId,
            colorMode = key.colorMode,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<SettingsFontConfigRoute> {
        SettingsFontConfigScreen(
            onBack = { backStack.removeLastOrNull() },
            onCreateClick = { backStack.add(SettingsFontCreateRoute()) },
            onEditClick = { id -> backStack.add(SettingsFontCreateRoute(fontGroupId = id)) },
        )
    }
    entry<SettingsFontCreateRoute> { key ->
        SettingsFontCreateScreen(
            fontGroupId = key.fontGroupId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
}
