package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.feature.tools.component.PluginUiSandboxBody
import org.koin.compose.koinInject

private val TopBarIconSize = 20.dp

// 插件独立页面薄壳：顶栏（返回/标题/刷新）+ 禁用兜底 + 沙箱主体。
@Composable
fun PluginUiScreen(
    pluginId: String,
    onBack: () -> Unit,
    pluginManager: PluginStore = koinInject(),
) {
    val plugins by pluginManager.plugins.collectAsStateWithLifecycle()
    val plugin = plugins.firstOrNull { it.manifest.id == pluginId }
    val uiSpec = plugin?.manifest?.ui
    val title = uiSpec?.title?.ifBlank { plugin.manifest.name }
        ?: plugin?.manifest?.name
        ?: stringResource(R.string.tools_hub_tab_plugin)
    var reloadNonce by remember(pluginId) { mutableIntStateOf(0) }

    PluginUiScaffold(
        title = title,
        onBack = onBack,
        onReload = { reloadNonce++ },
    ) { modifier ->
        if (plugin == null || uiSpec == null || !plugin.enabled || !plugin.uiEnabled) {
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.tools_plugin_ui_disabled),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            PluginUiSandboxBody(
                pluginId = pluginId,
                entryPath = uiSpec.entry.trimStart('/'),
                reloadNonce = reloadNonce,
                pluginManager = pluginManager,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun PluginUiScaffold(
    title: String,
    onBack: () -> Unit,
    onReload: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(AppIcons.Back, contentDescription = stringResource(R.string.settings_back), modifier = Modifier.size(TopBarIconSize))
                    }
                },
                actions = {
                    IconButton(onClick = onReload) {
                        Icon(AppIcons.Refresh, contentDescription = stringResource(R.string.tools_plugin_ui_reload), modifier = Modifier.size(TopBarIconSize))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            content(Modifier.weight(1f).fillMaxWidth())
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PluginUiScaffoldPreview() {
    MioTheme {
        PluginUiScaffold(title = "示例插件页面", onBack = {}, onReload = {}) { mod ->
            Box(modifier = mod.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无")
            }
        }
    }
}
