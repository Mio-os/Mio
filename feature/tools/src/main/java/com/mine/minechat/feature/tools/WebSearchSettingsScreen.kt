package com.mine.minechat.feature.tools

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WebSearchEngine
import org.koin.androidx.compose.koinViewModel

@Composable
fun WebSearchSettingsScreen(onBack: () -> Unit, viewModel: WebSearchSettingsViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    WebSearchSettingsContent(
        state, onBack, viewModel::onSelect, viewModel::onInput, viewModel::onSave, viewModel::onRemove, viewModel::onTest,
    )
}

@Composable
private fun WebSearchSettingsContent(
    state: WebSearchSettingsUiState,
    onBack: () -> Unit,
    onSelect: (WebSearchEngine) -> Unit,
    onInput: (String) -> Unit,
    onSave: () -> Unit,
    onRemove: () -> Unit,
    onTest: () -> Unit,
) {
    val enabled = state.saved != null && !state.busy
    val instance = state.draft.engine == WebSearchEngine.SEARXNG
    SettingsPage(title = stringResource(R.string.tools_web_search), onBack = onBack) {
        CardGroup(title = { Text("搜索服务") }) {
            WebSearchEngine.entries.forEach { engine ->
                item(
                    headlineContent = { Text(engine.label) },
                    supportingContent = {
                        when (engine) {
                            state.saved?.defaultEngine -> Text("默认服务")
                            state.draft.engine -> Text("正在编辑")
                            else -> if (state.saved?.connections?.containsKey(engine) == true) Text("已配置")
                        }
                    },
                    onClick = { if (enabled) onSelect(engine) },
                )
            }
        }
        EditorTextField(
            label = if (instance) "实例地址（开启 JSON 输出）" else "API Key",
            value = if (instance) state.draft.instanceUrl else state.draft.apiKey,
            onValueChange = onInput,
            enabled = enabled,
            visualTransformation = if (instance) VisualTransformation.None else PasswordVisualTransformation(),
        )
        TextButton(onClick = onSave, enabled = enabled && state.draft.configured) { Text("保存并设为默认") }
        TextButton(onClick = onTest, enabled = enabled && state.draft.configured) { Text("测试连接（可能计费）") }
        TextButton(onClick = onRemove, enabled = enabled && state.saved?.connections?.containsKey(state.draft.engine) == true) {
            Text("删除配置")
        }
        state.status?.let { Text(it) }
    }
}

@Preview
@Composable
private fun WebSearchSettingsPreview() {
    MineChatTheme {
        WebSearchSettingsContent(WebSearchSettingsUiState(), {}, {}, {}, {}, {}, {})
    }
}
