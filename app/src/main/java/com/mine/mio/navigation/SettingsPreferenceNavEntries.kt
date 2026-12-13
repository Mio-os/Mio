package com.mine.mio.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.mio.feature.settings.PreferenceChatScreen
import com.mine.mio.feature.settings.PreferenceDebugScreen
import com.mine.mio.feature.settings.PreferenceGeneralScreen
import com.mine.mio.feature.settings.PreferenceLayoutScreen
import com.mine.mio.feature.settings.PreferenceVisualScreen
import com.mine.mio.feature.settings.SettingsBackgroundScreen
import com.mine.mio.feature.settings.SettingsFontConfigScreen
import com.mine.mio.feature.settings.SettingsFontCreateScreen
import com.mine.mio.feature.settings.SettingsPreferencesScreen
import com.mine.mio.feature.settings.SettingsSurfacePackConfigScreen
import com.mine.mio.feature.settings.SettingsSurfacePackEditScreen
import com.mine.mio.feature.settings.SettingsThemeConfigScreen
import com.mine.mio.feature.settings.SettingsThemeCreateScreen
import com.mine.mio.feature.settings.SettingsThemeEditScreen
import com.mine.mio.feature.settings.navigation.PreferenceChatRoute
import com.mine.mio.feature.settings.navigation.PreferenceDebugRoute
import com.mine.mio.feature.settings.navigation.PreferenceGeneralRoute
import com.mine.mio.feature.settings.navigation.PreferenceLayoutRoute
import com.mine.mio.feature.settings.navigation.PreferenceVisualRoute
import com.mine.mio.feature.settings.navigation.SettingsBackgroundRoute
import com.mine.mio.feature.settings.navigation.SettingsFontConfigRoute
import com.mine.mio.feature.settings.navigation.SettingsFontCreateRoute
import com.mine.mio.feature.settings.navigation.SettingsPreferencesRoute
import com.mine.mio.feature.settings.navigation.SettingsSurfacePackConfigRoute
import com.mine.mio.feature.settings.navigation.SettingsSurfacePackEditRoute
import com.mine.mio.feature.settings.navigation.SettingsThemeConfigRoute
import com.mine.mio.feature.settings.navigation.SettingsThemeCreateRoute
import com.mine.mio.feature.settings.navigation.SettingsThemeEditRoute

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
            onBackgroundClick = { backStack.add(SettingsBackgroundRoute) },
        )
    }
    entry<SettingsBackgroundRoute> {
        SettingsBackgroundScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<PreferenceChatRoute> {
        PreferenceChatScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<PreferenceLayoutRoute> {
        PreferenceLayoutScreen(
            onBack = { backStack.removeLastOrNull() },
            onSurfacePackClick = { backStack.add(SettingsSurfacePackConfigRoute) },
        )
    }
    entry<SettingsSurfacePackConfigRoute> {
        SettingsSurfacePackConfigScreen(
            onBack = { backStack.removeLastOrNull() },
            onCreateClick = { templateId ->
                backStack.add(SettingsSurfacePackEditRoute(templateId = templateId))
            },
            onEditClick = { packId ->
                backStack.add(SettingsSurfacePackEditRoute(packId = packId))
            },
        )
    }
    entry<SettingsSurfacePackEditRoute> { key ->
        SettingsSurfacePackEditScreen(
            packId = key.packId,
            templateId = key.templateId,
            onBack = { backStack.removeLastOrNull() },
        )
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
            onEditClick = { id -> backStack.add(SettingsThemeEditRoute(themeId = id)) },
        )
    }
    entry<SettingsThemeCreateRoute> { key ->
        SettingsThemeCreateScreen(
            colorMode = key.colorMode,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<SettingsThemeEditRoute> { key ->
        SettingsThemeEditScreen(
            themeId = key.themeId,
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
