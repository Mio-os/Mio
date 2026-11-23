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
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginSettingSpec
import com.mine.mio.core.plugin.PluginSettingType
import com.mine.mio.core.plugin.PluginToolSpec
import com.mine.mio.feature.tools.component.PluginRuntimeStatusSection
import com.mine.mio.feature.tools.component.PluginSettingsSection
import com.mine.mio.feature.tools.component.ToolDescriptionCard
import org.koin.androidx.compose.koinViewModel

// 插件详情页：后台运行与保活态 + 配置表单（manifest.settings）+ AI 工具描述卡 + 随包技能与权限分级摘要 + 启停。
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
    val runtimeStatuses by viewModel.runtimeStatuses.collectAsStateWithLifecycle()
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
            runtimeStatus = runtimeStatuses[p.manifest.id],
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
    runtimeStatus: PluginRuntimeStatus?,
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
    val noPermission = stringResource(R.string.tools_plugin_no_permission)
    Column(
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        modifier = Modifier.padding(bottom = Dimens.spacingL),
    ) {
        if (plugin.manifest.runtime != null) {
            PluginRuntimeStatusSection(
                status = runtimeStatus,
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
            PlainToggleRow(stringResource(R.string.tools_plugin_enabled), plugin.enabled, onEnabledChange)
            if (plugin.skillNames.isNotEmpty()) {
                ReadOnlyFieldRow(stringResource(R.string.tools_plugin_skills_label), plugin.skillNames.joinToString(" · "))
            }
            ReadOnlyFieldRow(stringResource(R.string.tools_plugin_version_label), "v${plugin.manifest.version}")
            ReadOnlyFieldRow(
                stringResource(R.string.tools_plugin_install_permissions_label),
                formatPermissions(plugin.manifest.permissions).ifBlank { noPermission },
            )
        }
    }
}

private fun formatPermissions(keys: List<String>): String =
    PluginPermission.resolveAll(keys).joinToString(" · ") { p ->
        when (p.tier) {
            PluginPermissionTier.HIGH_RISK -> "${p.title}（高危）"
            PluginPermissionTier.PRIVACY -> "${p.title}（隐私）"
            PluginPermissionTier.STANDARD -> p.title
        }
    }

@Preview(showBackground = true)
@Composable
private fun PluginDetailScreenPreview() {
    MioTheme {
        val p = InstalledPlugin(
            manifest = PluginManifest(
                id = "weather", name = "天气查询", version = "1.0.0",
                permissions = listOf("http", "sessions.read"),
                settings = listOf(PluginSettingSpec(key = "api_key", label = "API Key", type = PluginSettingType.SECRET)),
                tools = listOf(PluginToolSpec(name = "weather_query", description = "查询指定城市的天气")),
            ),
            script = "", enabled = true, dir = java.io.File("."), skillNames = listOf("weather_report"),
        )
        SettingsPage(title = p.manifest.name, onBack = {}) {
            PluginDetailBody(
                p, emptyMap(), emptyMap(), emptyList(), emptyList(), null, DaemonState(), false, true,
                { _, _ -> }, { _, _, _ -> }, {}, {}, {}, {},
            )
        }
    }
}
