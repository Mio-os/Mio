package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.plugin.InstalledPlugin
import com.mine.minechat.core.plugin.PluginManifest
import com.mine.minechat.core.plugin.PluginPageSpec
import com.mine.minechat.core.plugin.PluginToolSpec
import kotlinx.serialization.json.buildJsonObject

// 插件分区内容体（D11 第三段）：已装列表（启停开关）+ 点条目出动作面板（打开页面 / 卸载）。
@Composable
internal fun PluginContent(
    plugins: List<InstalledPlugin>,
    onEnabledChange: (String, Boolean) -> Unit,
    onUninstall: (String) -> Unit,
    onOpenPage: (pluginId: String, pageId: String) -> Unit,
) {
    var sheetFor by remember { mutableStateOf<InstalledPlugin?>(null) }
    if (plugins.isEmpty()) {
        // 空态 = 公共 EmptyStateHint 双轴居中（MCP 页同款标准）；脱离滚动容器渲染——scroll 内 fillMaxSize 会退化成 wrap 高度
        com.mine.minechat.core.designsystem.component.EmptyStateHint(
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
                    item(
                        onClick = { sheetFor = plugin },
                        headlineContent = { Text(plugin.manifest.name) },
                        supportingContent = { Text(pluginSummary(plugin)) },
                        trailingContent = {
                            Switch(
                                checked = plugin.enabled,
                                onCheckedChange = { onEnabledChange(plugin.manifest.id, it) },
                            )
                        },
                    )
                }
            }
        }
    }
    sheetFor?.let { plugin ->
        val actions = buildList {
            if (plugin.manifest.pages.isNotEmpty()) {
                add(
                    SheetAction(
                        icon = AppIcons.Agent,
                        label = stringResource(R.string.tools_plugin_open_page),
                        onClick = {
                            onOpenPage(plugin.manifest.id, plugin.manifest.pages.first().id)
                            sheetFor = null
                        },
                    ),
                )
            }
            add(
                SheetAction(
                    icon = AppIcons.Settings_Delete,
                    label = stringResource(R.string.tools_plugin_uninstall),
                    destructive = true,
                    onClick = {
                        onUninstall(plugin.manifest.id)
                        sheetFor = null
                    },
                ),
            )
        }
        EntityActionSheet(
            title = plugin.manifest.name,
            actions = actions,
            onDismiss = { sheetFor = null },
        )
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
                        pages = listOf(PluginPageSpec(id = "home", title = "天气", layout = buildJsonObject { })),
                    ),
                    script = "",
                    enabled = true,
                    dir = java.io.File("."),
                ),
            ),
            onEnabledChange = { _, _ -> },
            onUninstall = {},
            onOpenPage = { _, _ -> },
        )
    }
}
