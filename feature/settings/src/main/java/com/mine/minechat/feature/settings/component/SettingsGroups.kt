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

/**
 * 设置主页四个分区气泡：
 * 通用（颜色模式 + 偏好设置）/ 功能配置（本地工具 + MCP + 知识库 + 工作环境）/ 应用数据 / 功能调试。
 * 组件无状态、只发点击回调；服务配置气泡早已独立成 [SettingsServiceGroup]，不在此文件。
 */

/** 通用设置气泡：颜色模式（图标 + 副文案 + 尾部选择 chip）+ 偏好设置入口 + 全局配置入口。 */
@Composable
internal fun SettingsGeneralGroup(
    colorMode: ColorMode,
    onColorModeSelect: (ColorMode) -> Unit,
    onPreferencesClick: () -> Unit,
    onGlobalConfigClick: () -> Unit,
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
        settingsEntryItem(
            onClick = onGlobalConfigClick,
            icon = AppIcons.Settings_Config,
            headlineRes = R.string.settings_global_config,
            supportingRes = R.string.settings_global_config_desc,
        )
    }
}

/** 功能配置气泡：本地工具（纯介绍）+ MCP（服务器管理）+ 知识库（RAG 检索资料库）+ 记忆（跨对话长期记忆）+ 工作环境（AI 工作区文件）+ 语音（云端 TTS/ASR 接入）+ 流程图（节点编排资产）。 */
@Composable
internal fun SettingsFeatureGroup(
    /** 「工具集合」聚合页（本地工具 + MCP）。 */
    onToolsClick: () -> Unit,
    onKnowledgeClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onWorkEnvClick: () -> Unit,
    onVoiceClick: () -> Unit,
    onFlowClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.settings_section_feature)) }) {
        // 本地工具 + MCP 合并成一个「工具集合」入口（2026-10-29 用户裁定）；图标沿用 MCP
        settingsEntryItem(
            onClick = onToolsClick,
            icon = AppIcons.Settings_Mcp,
            headlineRes = R.string.settings_tools_hub,
            supportingRes = R.string.settings_tools_hub_desc,
        )
        settingsEntryItem(
            onClick = onKnowledgeClick,
            icon = AppIcons.Settings_Knowledge,
            headlineRes = R.string.settings_knowledge,
            supportingRes = R.string.settings_knowledge_desc,
        )
        settingsEntryItem(
            onClick = onMemoryClick,
            icon = AppIcons.Settings_Memory,
            headlineRes = R.string.settings_memory,
            supportingRes = R.string.settings_memory_desc,
        )
        settingsEntryItem(
            onClick = onWorkEnvClick,
            icon = AppIcons.Settings_WorkEnv,
            headlineRes = R.string.settings_workenv,
            supportingRes = R.string.settings_workenv_desc,
        )
        settingsEntryItem(
            onClick = onVoiceClick,
            icon = AppIcons.Settings_Voice,
            headlineRes = R.string.settings_voice,
            supportingRes = R.string.settings_voice_desc,
        )
        settingsEntryItem(
            onClick = onFlowClick,
            icon = AppIcons.Settings_Flow,
            headlineRes = R.string.settings_flow,
            supportingRes = R.string.settings_flow_desc,
        )
    }
}

/** 应用数据气泡：数据详情（占用统计）+ 导入和导出（导出/恢复）。 */
@Composable
internal fun SettingsDataGroup(
    onDataUsageClick: () -> Unit,
    onDataManageClick: () -> Unit,
    modifier: Modifier = Modifier,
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
    }
}

/** 功能调试气泡：网络请求抓包 + LogCat 系统日志（两大调试功能，各自独立 feature 模块）。 */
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

/** 颜色模式副文案（SettingsGeneralGroup 专用，随气泡同迁）。 */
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
            onGlobalConfigClick = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsFeatureGroupPreview() {
    MineChatTheme {
        SettingsFeatureGroup(
            onToolsClick = {},
            onKnowledgeClick = {},
            onMemoryClick = {},
            onWorkEnvClick = {},
            onVoiceClick = {},
        )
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
