package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.plugin.BrokenPlugin
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginToolSpec
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 插件分区内容体：正常插件点行进详情、三点卸载；失效/不兼容旧插件显式展示，点击或三点均可一键彻底卸载清理。
@Composable
internal fun PluginContent(
    plugins: List<InstalledPlugin>,
    onOpenPlugin: (InstalledPlugin) -> Unit,
    onMoreClick: (InstalledPlugin) -> Unit,
    brokenPlugins: List<BrokenPlugin> = emptyList(),
    onUninstallBroken: (BrokenPlugin) -> Unit = {},
) {
    if (plugins.isEmpty() && brokenPlugins.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.tools_plugin_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current + MaterialTheme.mioSpacing.l, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            items(plugins, key = { it.manifest.id }, contentType = { "plugin" }) { plugin ->
                EntityCard(
                    title = plugin.manifest.name,
                    subtitle = pluginSummary(plugin),
                    onClick = { onOpenPlugin(plugin) },
                    leading = { EntityIcon(name = plugin.manifest.name) },
                    onMore = { onMoreClick(plugin) },
                )
            }
            items(brokenPlugins, key = { "broken:${it.id}" }, contentType = { "broken-plugin" }) { broken ->
                EntityCard(
                    title = broken.id,
                    subtitle = stringResource(R.string.tools_plugin_broken_subtitle, broken.reason),
                    onClick = { onUninstallBroken(broken) },
                    leading = { EntityIcon(name = broken.id) },
                    onMore = { onUninstallBroken(broken) },
                )
            }
        }
    }
}

private fun pluginSummary(plugin: InstalledPlugin): String = buildList {
    add("v${plugin.manifest.version}")
    if (plugin.manifest.runtime != null) add("后台运行")
    if (plugin.manifest.tools.isNotEmpty()) add("${plugin.manifest.tools.size} 工具")
    if (plugin.skillNames.isNotEmpty()) add("${plugin.skillNames.size} 技能")
    if (plugin.manifest.permissions.isNotEmpty()) add("${plugin.manifest.permissions.size} 权限")
}.joinToString(" · ")

@Preview(showBackground = true)
@Composable
private fun PluginContentPreview() {
    MioTheme {
        PluginContent(
            plugins = listOf(
                InstalledPlugin(
                    manifest = PluginManifest(
                        id = "weather", name = "天气", version = "1.0.0",
                        permissions = listOf("http"),
                        tools = listOf(PluginToolSpec(name = "weather_query", description = "查天气")),
                    ),
                    script = "", enabled = true, dir = java.io.File("."),
                ),
            ),
            brokenPlugins = listOf(BrokenPlugin("legacy_bot", java.io.File("."), "未知权限「channel」")),
            onOpenPlugin = {},
            onMoreClick = {},
            onUninstallBroken = {},
        )
    }
}
