package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.PlainToggleRow
import com.mine.minechat.core.designsystem.component.ReadOnlyFieldRow
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.plugin.InstalledPlugin
import com.mine.minechat.core.plugin.PluginManifest
import com.mine.minechat.core.plugin.PluginToolSpec
import com.mine.minechat.feature.tools.component.ToolDescriptionCard
import org.koin.androidx.compose.koinViewModel

// 插件详情页（2026-11-10 收口，对齐本地工具详情 + 提供商详情）：
// 第一分区 = 工具（一工具一张可编辑「给模型的描述」卡，卡间 2dp 与本地工具一致）；
// 最下方 = 配置区：启用插件裸行（无气泡，同提供商详情）+ 版本/权限只读行（只显示）。
// 卸载不在本页——收进插件列表行的三点菜单；纯工具源，无 UI DSL。
@Composable
fun PluginDetailScreen(
    pluginId: String,
    viewModel: PluginDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val plugins by viewModel.plugins.collectAsStateWithLifecycle()
    val overrides by viewModel.overrides.collectAsStateWithLifecycle()
    val plugin = plugins.firstOrNull { it.manifest.id == pluginId }

    SettingsPage(
        title = plugin?.manifest?.name ?: stringResource(R.string.tools_hub_tab_plugin),
        onBack = onBack,
    ) {
        val p = plugin ?: return@SettingsPage // 已卸载/坏目录：占位标题即反馈
        PluginDetailBody(
            plugin = p,
            overrides = overrides,
            onDescriptionChange = viewModel::onDescriptionChange,
            onEnabledChange = { viewModel.setEnabled(p.manifest.id, it) },
        )
    }
}

@Composable
private fun PluginDetailBody(
    plugin: InstalledPlugin,
    overrides: Map<String, String>,
    onDescriptionChange: (String, String) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
) {
    // CardGroup 的 content lambda 不是 @Composable 上下文 ⇒ 文案先在此处解析好再传进去
    val versionLabel = stringResource(R.string.tools_plugin_version_label)
    val permissionsLabel = stringResource(R.string.tools_plugin_install_permissions_label)
    val noPermission = stringResource(R.string.tools_plugin_no_permission)
    val enabledLabel = stringResource(R.string.tools_plugin_enabled)

    Column(
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        modifier = Modifier.padding(bottom = Dimens.spacingL),
    ) {
        // 第一分区：工具（可编辑描述卡，卡间 2dp——与本地工具详情同口径）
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
        // 最下方：配置区（启用裸行 + 版本/权限只读行）
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            PlainToggleRow(
                label = enabledLabel,
                checked = plugin.enabled,
                onCheckedChange = onEnabledChange,
            )
            ReadOnlyFieldRow(
                label = versionLabel,
                value = "v${plugin.manifest.version}",
            )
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
    MineChatTheme {
        PluginDetailScreenPreviewBody()
    }
}

@Composable
private fun PluginDetailScreenPreviewBody() {
    val p = InstalledPlugin(
        manifest = PluginManifest(
            id = "weather",
            name = "天气查询",
            version = "1.0.0",
            permissions = listOf("http"),
            tools = listOf(
                PluginToolSpec(name = "weather_query", description = "查询指定城市的天气，参数 city 为城市名"),
                PluginToolSpec(name = "weather_forecast", description = "查未来三天的天气预报"),
            ),
        ),
        script = "",
        enabled = true,
        dir = java.io.File("."),
    )
    SettingsPage(title = p.manifest.name, onBack = {}) {
        PluginDetailBody(
            plugin = p,
            overrides = emptyMap(),
            onDescriptionChange = { _, _ -> },
            onEnabledChange = {},
        )
    }
}
