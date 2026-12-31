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
import com.mine.mio.feature.settings.R

// 设置页「服务配置」气泡：助手 / 提供商 / 提示注入聚合页 三个入口（无状态，只发回调）
@Composable
internal fun SettingsServiceGroup(
    onAssistantClick: () -> Unit,
    onProviderClick: () -> Unit,
    // 「提示注入」聚合页（预设 / 显示正则 二合一）
    onPresetClick: () -> Unit,
    onServerNodesClick: () -> Unit = {},
    onNodeSecurityClick: () -> Unit = {},
    showNodeSecurity: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val iconPack = LocalMioIconPack.current
    CardGroup(
        modifier = modifier,
        title = { Text(stringResource(R.string.settings_section_service)) },
    ) {
        settingsEntryItem(
            onClick = onServerNodesClick,
            icon = iconPack.resolve(MioIconKey.SettingsServer),
            headlineRes = R.string.settings_server_nodes,
            supportingRes = R.string.settings_server_nodes_desc,
        )
        if (showNodeSecurity) {
            settingsEntryItem(
                onClick = onNodeSecurityClick,
                icon = iconPack.resolve(MioIconKey.Security),
                headlineRes = R.string.settings_node_security,
                supportingRes = R.string.settings_node_security_desc,
            )
        }
        settingsEntryItem(
            onClick = onAssistantClick,
            icon = iconPack.resolve(MioIconKey.SettingsAssistant),
            headlineRes = R.string.settings_section_assistant,
            supportingRes = R.string.settings_assistant_desc,
        )
        settingsEntryItem(
            onClick = onProviderClick,
            icon = iconPack.resolve(MioIconKey.SettingsModel),
            headlineRes = R.string.settings_provider,
            supportingRes = R.string.settings_provider_desc,
        )
        // 三件套合并成「提示注入」入口
        settingsEntryItem(
            onClick = onPresetClick,
            icon = iconPack.resolve(MioIconKey.SettingsPreset),
            headlineRes = R.string.settings_prompt_injection,
            supportingRes = R.string.settings_prompt_injection_desc,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsServiceGroupPreview() {
    MioTheme {
        SettingsServiceGroup(
            onAssistantClick = {},
            onProviderClick = {},
            onPresetClick = {},
        )
    }
}
