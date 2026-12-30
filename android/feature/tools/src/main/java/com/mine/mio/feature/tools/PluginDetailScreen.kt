package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginSettingSpec
import com.mine.mio.core.plugin.PluginSettingType
import com.mine.mio.core.plugin.PluginToolSpec
import com.mine.mio.feature.tools.component.PluginInfoSection
import com.mine.mio.feature.tools.component.PluginRuntimeStatusSection
import com.mine.mio.feature.tools.component.PluginSettingsSection
import com.mine.mio.feature.tools.component.PluginUiSection
import com.mine.mio.feature.tools.component.ToolDescriptionCard
import org.koin.androidx.compose.koinViewModel

// 插件详情页：运行与开关 + 独立页开关入口 + 配置分组 + AI 工具描述卡 + 版本/技能/权限标签。
@Composable
fun PluginDetailScreen(
    pluginId: String,
    viewModel: PluginDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onOpenPermissions: (() -> Unit)? = null,
    onOpenUi: (String) -> Unit = {},
) {
    val plugins by viewModel.plugins.collectAsStateWithLifecycle()
    val overrides by viewModel.overrides.collectAsStateWithLifecycle()
    val configValues by viewModel.configValues.collectAsStateWithLifecycle()
    val assistants by viewModel.assistants.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val runtimeStatuses by viewModel.runtimeStatuses.collectAsStateWithLifecycle()
    val daemonState by viewModel.daemonState.collectAsStateWithLifecycle()
    val isLocalAndroidNode by viewModel.isLocalAndroidNode.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    val plugin = plugins.firstOrNull { it.manifest.id == pluginId }

    LaunchedEffect(pluginId) { viewModel.loadConfig(pluginId) }
    LaunchedEffect(viewModel, snackbar) { viewModel.events.collect { snackbar.show(it) } }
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
            showLocalDaemonControls = isLocalAndroidNode,
            onDescriptionChange = viewModel::onDescriptionChange,
            onSettingChange = { key, value, immediate ->
                viewModel.onSettingChange(p.manifest.id, key, value, immediate)
            },
            onEnabledChange = { viewModel.setEnabled(p.manifest.id, it) },
            onUiEnabledChange = { viewModel.setUiEnabled(p.manifest.id, it) },
            onOpenUi = { onOpenUi(p.manifest.id) },
            onOpenPermissions = onOpenPermissions,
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
    onDescriptionChange: (String, String) -> Unit,
    onSettingChange: (String, String, Boolean) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onUiEnabledChange: (Boolean) -> Unit,
    onOpenUi: () -> Unit,
    onOpenPermissions: (() -> Unit)?,
    showLocalDaemonControls: Boolean = true,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        modifier = Modifier.padding(bottom = Dimens.spacingL),
    ) {
        PluginRuntimeStatusSection(
            enabled = plugin.enabled,
            hasRuntime = plugin.manifest.runtime != null,
            status = runtimeStatus,
            daemonState = daemonState,
            showLocalDaemonControls = showLocalDaemonControls,
            onEnabledChange = onEnabledChange,
            onOpenPermissions = if (showLocalDaemonControls) onOpenPermissions else null,
        )
        plugin.manifest.ui?.let { uiSpec ->
            PluginUiSection(
                title = uiSpec.title,
                pluginEnabled = plugin.enabled,
                uiEnabled = plugin.uiEnabled,
                onUiEnabledChange = onUiEnabledChange,
                onOpenUi = onOpenUi,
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
            PluginToolsSection(plugin.manifest.tools, overrides, onDescriptionChange)
        }
        PluginInfoSection(
            version = plugin.manifest.version,
            skillNames = plugin.skillNames,
            permissionKeys = plugin.manifest.permissions,
            hasMioExtension = plugin.manifest.hasMioExtension,
            mcpServerNames = plugin.manifest.mcpServers.map { it.name.ifBlank { it.id } },
        )
    }
}

@Composable
private fun PluginToolsSection(
    tools: List<PluginToolSpec>,
    overrides: Map<String, String>,
    onDescriptionChange: (String, String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioShapes.groupItemSpacing)) {
        Text(
            text = stringResource(R.string.tools_plugin_section_tools),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.styleColors.colorScheme.primary,
            modifier = Modifier.padding(start = Dimens.cardGroupTitleStart, bottom = Dimens.cardGroupTitleVertical),
        )
        tools.forEach { tool ->
            ToolDescriptionCard(
                title = tool.name,
                value = overrides[tool.name] ?: tool.description,
                onValueChange = { onDescriptionChange(tool.name, it) },
                label = stringResource(R.string.tools_local_tool_description_label),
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
                id = "weather", name = "天气查询", version = "1.0.0",
                permissions = listOf("http", "sessions.read", "sessions.write"),
                settings = listOf(PluginSettingSpec(key = "api_key", label = "API Key", type = PluginSettingType.SECRET)),
                tools = listOf(PluginToolSpec(name = "weather_query", description = "查询指定城市的天气")),
            ),
            script = "", enabled = true, dir = java.io.File("."), skillNames = listOf("weather_report"),
        )
        SettingsPage(title = p.manifest.name, onBack = {}) {
            PluginDetailBody(
                p, emptyMap(), emptyMap(), emptyList(), emptyList(), null, DaemonState(),
                { _, _ -> }, { _, _, _ -> }, {}, {}, {}, {},
            )
        }
    }
}
