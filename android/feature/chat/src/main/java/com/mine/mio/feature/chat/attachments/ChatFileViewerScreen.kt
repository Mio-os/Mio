package com.mine.mio.feature.chat.attachments

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.editor.doc.EditorDocument
import com.mine.mio.core.editor.format.FileKind
import com.mine.mio.core.editor.ui.AdvancedEditorPage
import com.mine.mio.core.editor.ui.AdvancedEditorUiState
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.R
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

// 聊天交付物/文档内置只读源码查看页（复用 core:editor 公共只读高亮页面 + 顶栏「外部打开」）。
@Composable
fun ChatFileViewerScreen(
    path: String,
    displayName: String,
    onBack: () -> Unit,
    viewModel: ChatFileViewerViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val snackbar = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()
    val readFailedText = stringResource(R.string.chat_file_read_failed)
    val truncatedHint = stringResource(R.string.chat_file_truncated_hint)
    val openFailedText = stringResource(R.string.chat_file_open_failed)
    val noAppText = stringResource(R.string.chat_file_no_external_app)
    var openingExternal by remember(path) { mutableStateOf(false) }

    LaunchedEffect(path, displayName) {
        viewModel.load(path, displayName, readFailedText, truncatedHint)
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    ChatFileViewerContent(
        state = state,
        openingExternal = openingExternal,
        onBack = onBack,
        onSnackbarConsumed = viewModel::onSnackbarConsumed,
        onOpenExternal = {
            if (openingExternal) return@ChatFileViewerContent
            openingExternal = true
            scope.launch {
                try {
                    val file = runSuspendCatching { viewModel.openLocalCopy(path) }
                        .onFailure { MineLog.w("ChatFileViewer", "下载外部打开副本失败：$path", it) }
                        .getOrNull()
                    if (file == null) {
                        snackbar.show(openFailedText, AppSnackbarType.Error)
                    } else if (!launchExternalFileViewer(context, file)) {
                        snackbar.show(noAppText, AppSnackbarType.Error)
                    }
                } finally {
                    openingExternal = false
                }
            }
        },
    )
}

@Composable
private fun ChatFileViewerContent(
    state: AdvancedEditorUiState,
    openingExternal: Boolean,
    onBack: () -> Unit,
    onSnackbarConsumed: () -> Unit,
    onOpenExternal: () -> Unit,
) {
    AdvancedEditorPage(
        state = state,
        onBack = onBack,
        onSave = null,
        onCommitBlock = { _, _, _ -> },
        onSnackbarConsumed = onSnackbarConsumed,
        extraTopBarActions = {
            MioTextButton(onClick = onOpenExternal, enabled = !openingExternal) {
                Text(
                    text = stringResource(R.string.chat_file_open_external),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun ChatFileViewerPreview() {
    MioTheme {
        ChatFileViewerContent(
            state = AdvancedEditorUiState(
                loading = false,
                document = EditorDocument.of("fun main() {\n    println(\"Hello Mio\")\n}"),
                title = "Main.kt",
                kind = FileKind.Kotlin,
                readOnly = true,
                lineCount = 3,
                charCount = 39,
            ),
            openingExternal = false,
            onBack = {},
            onSnackbarConsumed = {},
            onOpenExternal = {},
        )
    }
}
