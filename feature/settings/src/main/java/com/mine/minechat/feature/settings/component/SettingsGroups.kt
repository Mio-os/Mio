package com.mine.minechat.feature.settings.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.settingsEntryItem
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.feature.settings.R

// 设置主页四个分区气泡：通用 / 功能配置 / 应用数据 / 功能调试（无状态，只发回调）

// 通用设置气泡：颜色模式 + 偏好设置入口 + 全局配置入口
@Composable
internal fun SettingsGeneralGroup(
    colorMode: ColorMode,
    onColorModeSelect: (ColorMode) -> Unit,
    onPreferencesClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_section_general)) }) {
        item(
            leadingContent = { ColorModeIcon(colorMode = colorMode) },
            headlineContent = { Text(stringResource(R.string.settings_color_mode)) },
            supportingContent = { Text(colorModeSupportingText(colorMode)) },
            trailingContent = {
                ColorModeChip(
                    current = colorMode,
                    onSelect = onColorModeSelect,
                )
            },
        )
        settingsEntryItem(
            onClick = onPreferencesClick,
            icon = AppIcons.Settings_Preference,
            headlineRes = R.string.settings_preferences,
            supportingRes = R.string.settings_preferences_desc,
        )

    }
}

// Agent 配置入口。
@Composable
internal fun SettingsFeatureGroup(
    onAssistantConfigClick: () -> Unit,
    onToolsClick: () -> Unit,
    onKnowledgeMemoryClick: () -> Unit,
    onWorkEnvClick: () -> Unit,
    onExecutionClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_section_feature)) }) {
        settingsEntryItem(onAssistantConfigClick, AppIcons.Settings_Assistant,
            R.string.settings_assistant_config, R.string.settings_assistant_config_desc)
        settingsEntryItem(onToolsClick, AppIcons.Settings_Mcp,
            R.string.settings_tools_hub, R.string.settings_tools_hub_desc)
        settingsEntryItem(onKnowledgeMemoryClick, AppIcons.Settings_Knowledge,
            R.string.settings_knowledge_memory, R.string.settings_knowledge_memory_desc)
        settingsEntryItem(onWorkEnvClick, AppIcons.Settings_WorkEnv,
            R.string.settings_workenv, R.string.settings_workenv_desc)
        settingsEntryItem(onExecutionClick, AppIcons.Settings_Flow,
            R.string.settings_execution, R.string.settings_execution_desc)
    }
}

// 应用数据气泡：数据详情（占用统计）+ 导入和导出
@Composable
internal fun SettingsDataGroup(
    onDataUsageClick: () -> Unit,
    onDataManageClick: () -> Unit,
    modifier: Modifier = Modifier,
    onMediaClick: () -> Unit = {},
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_section_data)) }) {
        settingsEntryItem(
            onClick = onDataUsageClick,
            icon = AppIcons.Settings_DataUsage,
            headlineRes = R.string.settings_data_details,
            supportingRes = R.string.settings_data_details_desc,
        )
        settingsEntryItem(
            onClick = onDataManageClick,
            icon = AppIcons.Settings_Knowledge,
            headlineRes = R.string.settings_data_manage,
            supportingRes = R.string.settings_data_manage_desc,
        )
        settingsEntryItem(
            onClick = onMediaClick,
            icon = AppIcons.Settings_DataUsage,
            headlineRes = R.string.settings_media_title,
            supportingRes = R.string.settings_media_desc,
        )
    }
}

// 功能调试气泡：网络请求抓包 + LogCat 系统日志
@Composable
internal fun SettingsDebugGroup(
    onNetcaptureClick: () -> Unit,
    onLogcatClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_section_debug)) }) {
        settingsEntryItem(
            onClick = onNetcaptureClick,
            icon = AppIcons.Settings_Netcapture,
            headlineRes = R.string.settings_netcapture,
            supportingRes = R.string.settings_netcapture_desc,
        )
        settingsEntryItem(
            onClick = onLogcatClick,
            icon = AppIcons.Settings_Logcat,
            headlineRes = R.string.settings_logcat,
            supportingRes = R.string.settings_logcat_desc,
        )
    }
}

// 颜色模式副文案（SettingsGeneralGroup 专用）
@Composable
private fun colorModeSupportingText(mode: ColorMode): String = when (mode) {
    ColorMode.System -> stringResource(R.string.settings_color_mode_system)
    ColorMode.Light -> stringResource(R.string.settings_color_mode_light)
    ColorMode.Dark -> stringResource(R.string.settings_color_mode_dark)
}

@Preview(showBackground = true)
@Composable
private fun SettingsGeneralGroupPreview() {
    MineChatTheme {
        SettingsGeneralGroup(
            colorMode = ColorMode.System,
            onColorModeSelect = {},
            onPreferencesClick = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsFeatureGroupPreview() {
    MineChatTheme {
        SettingsFeatureGroup({}, {}, {}, {}, {})
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsDataGroupPreview() {
    MineChatTheme {
        SettingsDataGroup(onDataUsageClick = {}, onDataManageClick = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsDebugGroupPreview() {
    MineChatTheme {
        SettingsDebugGroup(onNetcaptureClick = {}, onLogcatClick = {})
    }
}
