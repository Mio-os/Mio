package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.plugin.InstalledPlugin
import com.mine.minechat.core.plugin.PluginManifest
import com.mine.minechat.core.plugin.PluginToolSpec
import org.koin.androidx.compose.koinViewModel

// 插件详情页（2026-11-09 复刻，同本地工具/MCP 详情待遇）：点插件条目直进；
// 正文 = 工具清单（名 + 给模型的描述）+ 权限行 + 卸载；纯工具源，无 UI DSL。
@Composable
fun PluginDetailScreen(
    pluginId: String,
    viewModel: PluginDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val plugins by viewModel.plugins.collectAsStateWithLifecycle()
    val plugin = plugins.firstOrNull { it.manifest.id == pluginId }

    SettingsPage(
        title = plugin?.manifest?.name ?: stringResource(R.string.tools_hub_tab_plugin),
        onBack = onBack,
    ) {
        val p = plugin ?: return@SettingsPage // 已卸载/坏目录：占位标题即反馈
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            modifier = Modifier.padding(bottom = Dimens.spacingL),
        ) {
            CardGroup {
                p.manifest.tools.forEach { tool ->
                    item(
                        headlineContent = { Text(tool.name) },
                        supportingContent = { Text(tool.description) },
                    )
                }
            }
            CardGroup {
                item(
                    headlineContent = { Text(stringResource(R.string.tools_plugin_detail_version, p.manifest.version)) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tools_plugin_install_permissions_label)) },
                    supportingContent = {
                        Text(
                            p.manifest.permissions.joinToString(" / ")
                                .ifBlank { stringResource(R.string.tools_plugin_no_permission) },
                        )
                    },
                )
                item(
                    onClick = { viewModel.uninstall(p.manifest.id) },
                    headlineContent = {
                        Text(
                            text = stringResource(R.string.tools_plugin_uninstall),
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                )
            }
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
            tools = listOf(PluginToolSpec(name = "weather_query", description = "查询指定城市的天气，参数 city 为城市名")),
        ),
        script = "",
        enabled = true,
        dir = java.io.File("."),
    )
    SettingsPage(title = p.manifest.name, onBack = {}) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            CardGroup {
                p.manifest.tools.forEach { tool ->
                    item(
                        headlineContent = { Text(tool.name) },
                        supportingContent = { Text(tool.description) },
                    )
                }
            }
        }
    }
}
