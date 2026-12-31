package com.mine.mio.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.assistant.component.AssistantListContent
import com.mine.mio.feature.assistant.component.rememberAssistantCardExport
import org.koin.androidx.compose.koinViewModel

@Composable
fun AssistantScreen(
    viewModel: AssistantViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onCreateClick: () -> Unit = {},
    onAssistantClick: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // 新建弹窗状态：名称直建；导入选完文件解析即建
    var showCreateDialog by remember { mutableStateOf(false) }
    var createName by remember { mutableStateOf("") }

    val context = LocalContext.current
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(viewModel) {
        viewModel.errors.collect { message ->
            snackbarState.show(message, AppSnackbarType.Error)
        }
    }
    val onImportFailed = {
        snackbarState.show(context.getString(R.string.assistant_import_failed), AppSnackbarType.Error)
    }
    val launchCardImport = rememberCardImportLauncher(
        onParsed = { parsed ->
            viewModel.onCreateFromCard(parsed, onFailed = onImportFailed) { id ->
                snackbarState.show(context.getString(R.string.assistant_import_success), AppSnackbarType.Success)
                onAssistantClick(id)
            }
            showCreateDialog = false
        },
        onFailed = onImportFailed,
    )

    val exportCard = rememberAssistantCardExport(viewModel)

    AssistantListContent(
        uiState = uiState,
        onBack = onBack,
        onCreateClick = { showCreateDialog = true },
        onAssistantClick = onAssistantClick,
        onCopy = viewModel::onCopy,
        onExport = exportCard,
        onDelete = viewModel::onDelete,
    )

    if (showCreateDialog) {
        AssistantCreateDialog(
            name = createName,
            onNameChange = { createName = it },
            // PNG 只选图片，JSON 只选 json
            onImportClick = { mime -> launchCardImport(mime) },
            onDismiss = {
                showCreateDialog = false
                createName = ""
            },
            onConfirm = {
                val name = createName
                showCreateDialog = false
                createName = ""
                viewModel.onCreate(name) { onAssistantClick(it) }
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantScreenPreview() {
    MioTheme {
        AssistantListContent(
            uiState = AssistantUiState(
                assistants = listOf(
                    AssistantListItem("a1", "默认助手", "默", "Claude Sonnet 5", isDefault = true),
                    AssistantListItem("a2", "默认助手（副本）", "默", "Claude Sonnet 5"),
                )
            ),
            onBack = {},
            onCreateClick = {},
            onAssistantClick = {},
            onCopy = {},
            onExport = {},
            onDelete = {},
        )
    }
}
