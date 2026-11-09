package com.mine.minechat.feature.tools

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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.tools.component.pluginpage.PluginNode
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.androidx.compose.koinViewModel

// 插件子页面宿主（D10，2026-11-09 改形：每插件一个 entry）：装载该插件声明的全部页面 DSL，
// 通用渲染器逐页渲染（多页 = 页标题小节）；动作结果回填底部结果区。
@Composable
fun PluginPageScreen(
    pluginId: String,
    viewModel: PluginPageViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    LaunchedEffect(pluginId) { viewModel.load(pluginId) }
    val plugin by viewModel.plugin.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val result by viewModel.result.collectAsStateWithLifecycle()

    SettingsPage(title = plugin?.manifest?.name ?: stringResource(R.string.tools_plugin_page_missing), onBack = onBack) {
        val p = plugin ?: return@SettingsPage // 缺插件：占位标题即反馈（卸载/坏目录才会到这里）
        if (p.pages.isEmpty()) {
            EmptyStateHint(text = stringResource(R.string.tools_plugin_no_page))
            return@SettingsPage
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            modifier = Modifier.padding(bottom = Dimens.spacingL),
        ) {
            val single = p.pages.size == 1
            p.pages.forEach { page ->
                if (!single) {
                    Text(
                        text = page.title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = Dimens.spacingS),
                    )
                }
                PluginNode(
                    node = page.layout,
                    state = state,
                    onInput = viewModel::onInput,
                    onAction = { viewModel.runAction(p.manifest.id, it) },
                )
            }
            result?.let { Text(text = it) }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PluginPageScreenPreview() {
    MineChatTheme {
        PluginPageScreenPreviewBody()
    }
}

@Composable
private fun PluginPageScreenPreviewBody() {
    val layout = buildJsonObject {
        put("type", "column")
        put("children", kotlinx.serialization.json.buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("value", "天气查询")
            })
            add(buildJsonObject {
                put("type", "input")
                put("id", "city")
                put("label", "城市")
            })
            add(buildJsonObject {
                put("type", "button")
                put("label", "查询")
                put("action", "weather_query")
            })
        })
    }
    SettingsPage(title = "天气", onBack = {}) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            PluginNode(
                node = layout,
                state = PluginPageUiState(inputs = mapOf("city" to "东京")),
                onInput = { _, _ -> },
                onAction = {},
            )
            Text("晴，18℃")
        }
    }
}
