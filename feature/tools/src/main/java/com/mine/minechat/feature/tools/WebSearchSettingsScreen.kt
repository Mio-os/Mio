package com.mine.minechat.feature.tools

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.PlainToggleRow
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchEngine
import com.mine.minechat.core.model.WebSearchService
import org.koin.androidx.compose.koinViewModel

@Composable
fun WebSearchSettingsScreen(
    id: String?,
    engine: WebSearchEngine?,
    onBack: () -> Unit,
    viewModel: WebSearchSettingsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    val enableError = stringResource(R.string.tools_web_search_enable_error)
    LaunchedEffect(viewModel, snackbar, enableError) {
        viewModel.enableErrors.collect { snackbar.show(enableError, AppSnackbarType.Error) }
    }
    LaunchedEffect(id, engine) { viewModel.load(id, engine) }
    LaunchedEffect(state.finished) { if (state.finished) onBack() }
    WebSearchSettingsContent(state, onBack, viewModel::onEdit, viewModel::onSave, viewModel::onTest, viewModel::onSetEnabled)
}

@Composable
private fun WebSearchSettingsContent(
    state: WebSearchSettingsUiState,
    onBack: () -> Unit,
    onEdit: ((WebSearchService) -> WebSearchService) -> Unit,
    onSave: () -> Unit,
    onTest: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
) {
    val service = state.draft
    SettingsPage(
        title = service?.connection?.engine?.label ?: "搜索服务",
        onBack = onBack,
        topBarActions = {
            TextButton(onClick = onSave, enabled = service != null && !state.busy) {
                Text(stringResource(R.string.tools_web_search_save))
            }
        },
    ) {
        if (service != null) {
            SearchServiceFields(service, state.creating, state.busy, onEdit)
            TextButton(onClick = onTest, enabled = !state.busy && service.connection.configured) {
                Text("测试连接（可能计费）")
            }
            PlainToggleRow(
                label = stringResource(R.string.tools_web_search_service_enabled),
                checked = service.enabled,
                onCheckedChange = onSetEnabled,
                enabled = !state.busy,
            )
            state.status?.let { Text(it) }
        } else if (!state.loading) {
            Text("此服务已删除")
        }
    }
}

@Composable
private fun SearchServiceFields(
    service: WebSearchService,
    creating: Boolean,
    busy: Boolean,
    onEdit: ((WebSearchService) -> WebSearchService) -> Unit,
) {
    EditorTextField("显示名称", service.displayName, { value -> onEdit { it.copy(displayName = value) } }, enabled = !busy)
    EditorTextField(
        "工具标识符", service.toolName, { value -> onEdit { it.copy(toolName = value) } },
        readOnly = !creating, enabled = !busy,
    )
    val connection = service.connection
    if (connection.engine == WebSearchEngine.SEARXNG) {
        EditorTextField(
            "实例地址（开启 JSON 输出）", connection.instanceUrl,
            { value -> onEdit { it.copy(connection = it.connection.copy(instanceUrl = value)) } }, enabled = !busy,
        )
    } else {
        EditorTextField(
            "API Key", connection.apiKey,
            { value -> onEdit { it.copy(connection = it.connection.copy(apiKey = value)) } },
            enabled = !busy, visualTransformation = PasswordVisualTransformation(),
        )
    }
    if (connection.engine == WebSearchEngine.ZHIPU) {
        EditorTextField(
            "搜索引擎", connection.zhipuEngine,
            { value -> onEdit { it.copy(connection = it.connection.copy(zhipuEngine = value)) } }, enabled = !busy,
        )
    }
}

@Preview
@Composable
private fun WebSearchSettingsPreview() {
    MineChatTheme {
        val service = WebSearchService("preview", "zhipu_search", "智谱搜索", WebSearchConnection(WebSearchEngine.ZHIPU))
        WebSearchSettingsContent(WebSearchSettingsUiState(service, creating = true), {}, {}, {}, {}, {})
    }
}
