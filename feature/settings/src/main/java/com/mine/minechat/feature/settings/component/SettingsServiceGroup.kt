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
import com.mine.minechat.feature.settings.R

/**
 * 设置页「服务配置」气泡：助手 / 提供商 / 预设 / 世界书 / 正则表达式 五个入口。
 * 前两项进助手与提供商 feature；后三项为全局级酒馆三件套（阶段 H），
 * 进各自 feature 列表页（世界书 / 正则另有助手级入口，走助手详情，不经此处）。
 * 组件无状态，只发点击回调；从 SettingsScreen 拆出以守 200 行软上限。
 */
@Composable
internal fun SettingsServiceGroup(
    onAssistantClick: () -> Unit,
    onProviderClick: () -> Unit,
    onPresetClick: () -> Unit,
    onWorldBookClick: () -> Unit,
    onRegexClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(
        modifier = modifier,
        title = { Text(stringResource(R.string.settings_section_service)) },
    ) {
        settingsEntryItem(
            onClick = onAssistantClick,
            icon = AppIcons.Settings_Assistant,
            headlineRes = R.string.settings_section_assistant,
            supportingRes = R.string.settings_assistant_desc,
        )
        settingsEntryItem(
            onClick = onProviderClick,
            icon = AppIcons.Settings_Model,
            headlineRes = R.string.settings_provider,
            supportingRes = R.string.settings_provider_desc,
        )
        settingsEntryItem(
            onClick = onPresetClick,
            icon = AppIcons.Settings_Preset,
            headlineRes = R.string.settings_preset,
            supportingRes = R.string.settings_preset_desc,
        )
        settingsEntryItem(
            onClick = onWorldBookClick,
            icon = AppIcons.Settings_WorldBook,
            headlineRes = R.string.settings_worldbook,
            supportingRes = R.string.settings_worldbook_desc,
        )
        settingsEntryItem(
            onClick = onRegexClick,
            icon = AppIcons.Settings_Regex,
            headlineRes = R.string.settings_regex,
            supportingRes = R.string.settings_regex_desc,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsServiceGroupPreview() {
    MineChatTheme {
        SettingsServiceGroup(
            onAssistantClick = {},
            onProviderClick = {},
            onPresetClick = {},
            onWorldBookClick = {},
            onRegexClick = {},
        )
    }
}
