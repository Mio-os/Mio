package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.PlainToggleRow
import com.mine.mio.core.designsystem.component.ReadOnlyFieldRow
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.tool.ChannelStatus
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginSettingSpec
import com.mine.mio.core.plugin.PluginSettingType
import com.mine.mio.core.plugin.PluginToolSpec
import com.mine.mio.feature.tools.component.PluginChannelStatusSection
import com.mine.mio.feature.tools.component.PluginSettingsSection
import com.mine.mio.feature.tools.component.ToolDescriptionCard
import org.koin.androidx.compose.koinViewModel

// 插件详情页：通道运行与保活态 + 配置与绑定（manifest.settings）+ 工具描述卡 + 随包技能摘要 + 启停与元信息。
@Composable
fun PluginDetailScreen(
    pluginId: String,
    viewModel: PluginDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val plugins by viewModel.plugins.collectAsStateWithLifecycle()
    val overrides by viewModel.overrides.collectAsStateWithLifecycle()
    val configValues by viewModel.configValues.collectAsStateWithLifecycle()
    val assistants by viewModel.assistants.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val channelStatuses by viewModel.channelStatuses.collectAsStateWithLifecycle()
    val daemonState by viewModel.daemonState.collectAsStateWithLifecycle()
    val batteryIgnored by viewModel.batteryIgnored.collectAsStateWithLifecycle()
    val notificationAllowed by viewModel.notificationAllowed.collectAsStateWithLifecycle()
    val plugin = plugins.firstOrNull { it.manifest.id == pluginId }

    LaunchedEffect(pluginId) { viewModel.loadConfig(pluginId) }
    LifecycleResumeEffect(pluginId) {
        viewModel.refreshKeepAliveStatus()
        onPauseOrDispose {}
    }

    SettingsPage(
        title = plugin?.manifest?.name ?: stringResource(R.string.tools_hub_tab_plugin),
        onBack = onBack,
    ) {
        val p = plugin ?: return@SettingsPage
        PluginDetailBody(
            plugin = p,
            overrides = overrides,
            configValues = configValues,
            assistants = assistants,
            sessions = sessions,
            channelStatus = channelStatuses[p.manifest.id],
            daemonState = daemonState,
            batteryIgnored = batteryIgnored,
            notificationAllowed = notificationAllowed,
            onDescriptionChange = viewModel::onDescriptionChange,
            onSettingChange = { key, value, immediate ->
                viewModel.onSettingChange(p.manifest.id, key, value, immediate)
            },
            onEnabledChange = { viewModel.setEnabled(p.manifest.id, it) },
            onRequestBatteryOptimization = viewModel::onRequestBatteryOptimization,
            onOpenNotificationSettings = viewModel::onOpenNotificationSettings,
            onOpenAutoStartSettings = viewModel::onOpenAutoStartSettings,
        )
    }
}

@Composable
private fun PluginDetailBody(
    plugin: InstalledPlugin,
    overrides: Map<String, String>,
    configValues: Map<String, String>,
    assistants: List<PluginPickerOption>,
    sessions: List<PluginPickerOption>,
    channelStatus: ChannelStatus?,
    daemonState: DaemonState,
    batteryIgnored: Boolean,
    notificationAllowed: Boolean,
    onDescriptionChange: (String, String) -> Unit,
    onSettingChange: (String, String, Boolean) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
) {
    val versionLabel = stringResource(R.string.tools_plugin_version_label)
    val permissionsLabel = stringResource(R.string.tools_plugin_install_permissions_label)
    val skillsLabel = stringResource(R.string.tools_plugin_skills_label)
    val noPermission = stringResource(R.string.tools_plugin_no_permission)
    val enabledLabel = stringResource(R.string.tools_plugin_enabled)

    Column(
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        modifier = Modifier.padding(bottom = Dimens.spacingL),
    ) {
        if (plugin.manifest.channel != null) {
            PluginChannelStatusSection(
                status = channelStatus,
                daemonState = daemonState,
                batteryIgnored = batteryIgnored,
                notificationAllowed = notificationAllowed,
                onRequestBatteryOptimization = onRequestBatteryOptimization,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onOpenAutoStartSettings = onOpenAutoStartSettings,
            )
        }
        if (plugin.manifest.settings.isNotEmpty()) {
            PluginSettingsSection(
                settings = plugin.manifest.settings,
                values = configValues,
                assistants = assistants,
                sessions = sessions,
                onSettingChange = onSettingChange,
            )
        }
        if (plugin.manifest.tools.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.cardGroupItemSpacing)) {
                plugin.manifest.tools.forEach { tool ->
                    ToolDescriptionCard(
                        title = tool.name,
                        value = overrides[tool.name] ?: tool.description,
                        onValueChange = { onDescriptionChange(tool.name, it) },
                        label = stringResource(R.string.tools_local_tool_description_label),
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            PlainToggleRow(label = enabledLabel, checked = plugin.enabled, onCheckedChange = onEnabledChange)
            if (plugin.skillNames.isNotEmpty()) {
                ReadOnlyFieldRow(label = skillsLabel, value = plugin.skillNames.joinToString(" · "))
            }
            ReadOnlyFieldRow(label = versionLabel, value = "v${plugin.manifest.version}")
            ReadOnlyFieldRow(
                label = permissionsLabel,
                value = plugin.manifest.permissions.joinToString(" / ").ifBlank { noPermission },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PluginDetailScreenPreview() {
    MioTheme {
        val p = InstalledPlugin(
            manifest = PluginManifest(
                id = "weather",
                name = "天气查询",
                version = "1.0.0",
                permissions = listOf("http"),
                settings = listOf(PluginSettingSpec(key = "api_key", label = "API Key", type = PluginSettingType.SECRET)),
                tools = listOf(PluginToolSpec(name = "weather_query", description = "查询指定城市的天气")),
            ),
            script = "",
            enabled = true,
            dir = java.io.File("."),
            skillNames = listOf("weather_report"),
        )
        SettingsPage(title = p.manifest.name, onBack = {}) {
            PluginDetailBody(
                plugin = p,
                overrides = emptyMap(),
                configValues = emptyMap(),
                assistants = emptyList(),
                sessions = emptyList(),
                channelStatus = null,
                daemonState = DaemonState(),
                batteryIgnored = false,
                notificationAllowed = true,
                onDescriptionChange = { _, _ -> },
                onSettingChange = { _, _, _ -> },
                onEnabledChange = {},
                onRequestBatteryOptimization = {},
                onOpenNotificationSettings = {},
                onOpenAutoStartSettings = {},
            )
        }
    }
}
