package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.plugin.InstalledPlugin
import com.mine.minechat.core.plugin.PluginManifest
import com.mine.minechat.core.plugin.PluginToolSpec

// 插件分区内容体（D11 第三段，2026-11-09 改形：插件收窄为纯工具源）：
// 点条目原地展开 = 工具清单 + 权限 + 卸载；启停 Switch 常驻行尾；无子页面无动作面板。
@Composable
internal fun PluginContent(
    plugins: List<InstalledPlugin>,
    onEnabledChange: (String, Boolean) -> Unit,
    onUninstall: (String) -> Unit,
) {
    var expandedId by remember { mutableStateOf<String?>(null) }
    if (plugins.isEmpty()) {
        // 空态 = 公共 EmptyStateHint 双轴居中（MCP 页同款标准）；脱离滚动容器渲染——scroll 内 fillMaxSize 会退化成 wrap 高度
        EmptyStateHint(
            text = stringResource(R.string.tools_plugin_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            CardGroup {
                plugins.forEach { plugin ->
                    expandableItem(
                        expanded = expandedId == plugin.manifest.id,
                        onExpandedChange = { expandedId = if (it) plugin.manifest.id else null },
                        headlineContent = { Text(plugin.manifest.name) },
                        supportingContent = { Text(pluginSummary(plugin)) },
                        trailingContent = {
                            Switch(
                                checked = plugin.enabled,
                                onCheckedChange = { onEnabledChange(plugin.manifest.id, it) },
                            )
                        },
                        expandedContent = { PluginExpandedPanel(plugin, onUninstall) },
                    )
                }
            }
        }
    }
}

// 展开面板：工具逐条（名 + 给模型的描述）+ 权限行 + 卸载按钮。
@Composable
private fun PluginExpandedPanel(plugin: InstalledPlugin, onUninstall: (String) -> Unit) {
    Column(
        modifier = Modifier.padding(bottom = Dimens.spacingM),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        plugin.manifest.tools.forEach { tool ->
            Text("· ${tool.name}：${tool.description}")
        }
        plugin.manifest.permissions.takeIf { it.isNotEmpty() }?.let {
            Text(stringResource(R.string.tools_plugin_install_permissions, it.joinToString(" / ")))
        }
        TextButton(onClick = { onUninstall(plugin.manifest.id) }) {
            Text(
                text = stringResource(R.string.tools_plugin_uninstall),
                color = androidx.compose.material3.MaterialTheme.colorScheme.error,
            )
        }
    }
}

// 摘要行：版本 · 工具 N 件 · 权限（无权限则省略）。
private fun pluginSummary(plugin: InstalledPlugin): String {
    val perms = plugin.manifest.permissions.joinToString(" / ")
    val base = "v${plugin.manifest.version} · ${plugin.manifest.tools.size} 工具"
    return if (perms.isBlank()) base else "$base · $perms"
}

@Preview(showBackground = true)
@Composable
private fun PluginContentPreview() {
    MineChatTheme {
        PluginContent(
            plugins = listOf(
                InstalledPlugin(
                    manifest = PluginManifest(
                        id = "weather",
                        name = "天气",
                        version = "1.0.0",
                        permissions = listOf("http"),
                        tools = listOf(PluginToolSpec(name = "weather_query", description = "查天气")),
                    ),
                    script = "",
                    enabled = true,
                    dir = java.io.File("."),
                ),
            ),
            onEnabledChange = { _, _ -> },
            onUninstall = {},
        )
    }
}
