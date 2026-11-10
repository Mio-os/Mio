package com.mine.minechat.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.settings.MaterialEditorScreen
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
import com.mine.minechat.feature.settings.navigation.PreferenceMaterialRoute
import com.mine.minechat.feature.settings.navigation.PreferenceVisualRoute
import com.mine.minechat.feature.settings.navigation.SettingsFontConfigRoute
import com.mine.minechat.feature.settings.navigation.SettingsFontCreateRoute
import com.mine.minechat.feature.settings.navigation.SettingsPreferencesRoute
import com.mine.minechat.feature.settings.navigation.SettingsThemeConfigRoute
import com.mine.minechat.feature.settings.navigation.SettingsThemeCreateRoute

// 偏好设置域 entry 装配：偏好首页 + 外观/聊天/布局/通用/调试五子页 + 主题与字体配置及新建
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
    entry<PreferenceMaterialRoute> {
        MaterialEditorScreen(onBack = { backStack.removeLastOrNull() })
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
        PreferenceDebugScreen(
            onBack = { backStack.removeLastOrNull() },
            onMaterialClick = { backStack.add(PreferenceMaterialRoute) },
        )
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
