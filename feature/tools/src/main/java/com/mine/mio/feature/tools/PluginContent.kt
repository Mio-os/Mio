package com.mine.mio.feature.tools

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginToolSpec

// 插件分区内容体（2026-11-10 对齐 MCP 列表同款公共件）：
// 行 = 左侧图标 + 主标题 + 副标题（版本 · 工具数 · 权限）+ 右侧三点（卸载入口）；
// 点行直进详情（工具描述卡 + 配置区）；启停开关收进详情页，列表不再带 Switch；纯工具源无 UI DSL。
@Composable
internal fun PluginContent(
    plugins: List<InstalledPlugin>,
    onOpenPlugin: (InstalledPlugin) -> Unit,
    onMoreClick: (InstalledPlugin) -> Unit,
) {
    if (plugins.isEmpty()) {
        // 空态 = 公共 EmptyStateHint 双轴居中（MCP 页同款标准）；脱离滚动容器渲染——scroll 内 fillMaxSize 会退化成 wrap 高度
        EmptyStateHint(
            text = stringResource(R.string.tools_plugin_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current + Dimens.spacingL, bottom = Dimens.segmentTabClearance),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            items(plugins, key = { it.manifest.id }) { plugin ->
                EntityCard(
                    title = plugin.manifest.name,
                    subtitle = pluginSummary(plugin),
                    onClick = { onOpenPlugin(plugin) },
                    leading = { EntityIcon(name = plugin.manifest.name) },
                    onMore = { onMoreClick(plugin) },
                )
            }
        }
    }
}

// 摘要行：版本 · 工具 N 件 · 技能 M 件 · 权限（0 计数与空权限省略）。
private fun pluginSummary(plugin: InstalledPlugin): String = buildList {
    add("v${plugin.manifest.version}")
    if (plugin.manifest.channel != null) add("通道")
    if (plugin.manifest.tools.isNotEmpty()) add("${plugin.manifest.tools.size} 工具")
    if (plugin.skillNames.isNotEmpty()) add("${plugin.skillNames.size} 技能")
    val perms = plugin.manifest.permissions.joinToString(" / ")
    if (perms.isNotBlank()) add(perms)
}.joinToString(" · ")

@Preview(showBackground = true)
@Composable
private fun PluginContentPreview() {
    MioTheme {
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
            onOpenPlugin = {},
            onMoreClick = {},
        )
    }
}
