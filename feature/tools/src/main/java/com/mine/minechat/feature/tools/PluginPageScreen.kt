package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.plugin.PluginManifest
import com.mine.minechat.core.plugin.PluginPageSpec
import com.mine.minechat.core.plugin.PluginToolSpec
import com.mine.minechat.feature.tools.component.pluginpage.PluginNode
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.androidx.compose.koinViewModel

// 插件页面宿主（D10 参数化路由）：所有插件的 UI DSL 页共用本页 + 通用渲染器；动作结果回填底部结果区。
@Composable
fun PluginPageScreen(
    pluginId: String,
    pageId: String,
    viewModel: PluginPageViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    LaunchedEffect(pluginId, pageId) { viewModel.load(pluginId, pageId) }
    val page by viewModel.page.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val result by viewModel.result.collectAsStateWithLifecycle()

    SettingsPage(title = page?.spec?.title ?: stringResource(R.string.tools_plugin_page_missing), onBack = onBack) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            modifier = Modifier.padding(bottom = Dimens.spacingL),
        ) {
            page?.let { p ->
                PluginNode(
                    node = p.spec.layout,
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
