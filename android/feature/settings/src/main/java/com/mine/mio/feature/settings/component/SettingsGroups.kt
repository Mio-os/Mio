package com.mine.mio.feature.settings.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.settingsEntryItem
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ColorMode
import com.mine.mio.feature.settings.R

// 设置主页四个分区气泡：通用 / 功能配置 / 应用数据 / 功能调试（无状态，只发回调）

// 通用设置气泡：颜色模式 + 偏好设置入口 + 全局配置入口
@Composable
internal fun SettingsGeneralGroup(
    colorMode: ColorMode,
    onColorModeSelect: (ColorMode) -> Unit,
    onPreferencesClick: () -> Unit,
    onGlobalConfigClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconPack = LocalMioIconPack.current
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
            icon = iconPack.resolve(MioIconKey.HomeSettings),
            headlineRes = R.string.settings_preferences,
            supportingRes = R.string.settings_preferences_desc,
        )
        settingsEntryItem(
            onClick = onGlobalConfigClick,
            icon = iconPack.resolve(MioIconKey.SettingsConfig),
            headlineRes = R.string.settings_global_config,
            supportingRes = R.string.settings_global_config_desc,
        )
    }
}

// 功能配置气泡：工具集合 / 知识库 / 技能 / 记忆 / 自动化与流程图 / 工作环境 / 权限
@Composable
internal fun SettingsFeatureGroup(
    // 「工具集合」聚合页（本地工具 + MCP）
    onToolsClick: () -> Unit,
    onKnowledgeClick: () -> Unit,
    onSkillClick: () -> Unit = {},
    onMemoryClick: () -> Unit,
    onContainerClick: () -> Unit,
    onAutomationClick: () -> Unit = {},
    onPermissionsClick: () -> Unit = {},
    showKnowledge: Boolean = true,
    showSkills: Boolean = true,
    showMemory: Boolean = true,
    showAutomation: Boolean = true,
    showContainer: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val iconPack = LocalMioIconPack.current
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_section_feature)) }) {
        // 本地工具 + MCP 合并成「工具集合」入口
        settingsEntryItem(
            onClick = onToolsClick,
            icon = iconPack.resolve(MioIconKey.SettingsMcp),
            headlineRes = R.string.settings_tools_hub,
            supportingRes = R.string.settings_tools_hub_desc,
        )
        if (showKnowledge) {
            settingsEntryItem(
                onClick = onKnowledgeClick,
                icon = iconPack.resolve(MioIconKey.SettingsKnowledge),
                headlineRes = R.string.settings_knowledge,
                supportingRes = R.string.settings_knowledge_desc,
            )
        }
        if (showSkills) {
            settingsEntryItem(
                onClick = onSkillClick,
                icon = iconPack.resolve(MioIconKey.SettingsSkill),
                headlineRes = R.string.settings_skill,
                supportingRes = R.string.settings_skill_desc,
            )
        }
        if (showMemory) {
            settingsEntryItem(
                onClick = onMemoryClick,
                icon = iconPack.resolve(MioIconKey.SettingsMemory),
                headlineRes = R.string.settings_memory,
                supportingRes = R.string.settings_memory_desc,
            )
        }
        if (showAutomation) {
            settingsEntryItem(
                onClick = onAutomationClick,
                icon = iconPack.resolve(MioIconKey.AiAgent),
                headlineRes = R.string.settings_automation_flow,
                supportingRes = R.string.settings_automation_flow_desc,
            )
        }
        if (showContainer) {
            settingsEntryItem(
                onClick = onContainerClick,
                icon = iconPack.resolve(MioIconKey.SettingsContainer),
                headlineRes = R.string.settings_container,
                supportingRes = R.string.settings_container_desc,
            )
        }
        settingsEntryItem(
            onClick = onPermissionsClick,
            icon = iconPack.resolve(MioIconKey.Security),
            headlineRes = R.string.settings_permissions,
            supportingRes = R.string.settings_permissions_desc,
        )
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
    val iconPack = LocalMioIconPack.current
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_section_data)) }) {
        settingsEntryItem(
            onClick = onDataUsageClick,
            icon = iconPack.resolve(MioIconKey.SettingsDataUsage),
            headlineRes = R.string.settings_data_details,
            supportingRes = R.string.settings_data_details_desc,
        )
        settingsEntryItem(
            onClick = onDataManageClick,
            icon = iconPack.resolve(MioIconKey.SettingsKnowledge),
            headlineRes = R.string.settings_data_manage,
            supportingRes = R.string.settings_data_manage_desc,
        )
        settingsEntryItem(
            onClick = onMediaClick,
            icon = iconPack.resolve(MioIconKey.SettingsMediaRelay),
            headlineRes = R.string.settings_media_title,
            supportingRes = R.string.settings_media_desc,
        )
    }
}

/** 功能调试气泡：网络请求抓包 + LogCat 系统日志。 */
@Composable
internal fun SettingsDebugGroup(
    onNetcaptureClick: () -> Unit,
    onLogcatClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconPack = LocalMioIconPack.current
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_section_debug)) }) {
        settingsEntryItem(
            onClick = onNetcaptureClick,
            icon = iconPack.resolve(MioIconKey.SettingsNetcapture),
            headlineRes = R.string.settings_netcapture,
            supportingRes = R.string.settings_netcapture_desc,
        )
        settingsEntryItem(
            onClick = onLogcatClick,
            icon = iconPack.resolve(MioIconKey.SettingsLogcat),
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
    MioTheme {
        SettingsGeneralGroup(
            colorMode = ColorMode.System,
            onColorModeSelect = {},
            onPreferencesClick = {},
            onGlobalConfigClick = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsFeatureGroupPreview() {
    MioTheme {
        SettingsFeatureGroup(
            onToolsClick = {},
            onKnowledgeClick = {},
            onSkillClick = {},
            onMemoryClick = {},
            onContainerClick = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsDataGroupPreview() {
    MioTheme {
        SettingsDataGroup(onDataUsageClick = {}, onDataManageClick = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsDebugGroupPreview() {
    MioTheme {
        SettingsDebugGroup(onNetcaptureClick = {}, onLogcatClick = {})
    }
}
