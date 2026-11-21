package com.mine.minechat.feature.knowledge

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.editor.doc.EditorDocument
import com.mine.minechat.core.editor.ui.AdvancedEditorPage
import com.mine.minechat.core.editor.ui.AdvancedEditorUiState
import org.koin.androidx.compose.koinViewModel

@Composable
fun KnowledgeDocumentScreen(
    docId: String,
    name: String,
    onBack: () -> Unit,
    viewModel: KnowledgeDocumentViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(docId) { viewModel.load(docId) }
    KnowledgeDocumentContent(
        state = state.editor.copy(
            title = state.editor.title.ifEmpty { name },
            errorText = state.error?.let { stringResource(it) },
        ),
        onBack = onBack,
    )
}

@Composable
private fun KnowledgeDocumentContent(state: AdvancedEditorUiState, onBack: () -> Unit) {
    AdvancedEditorPage(
        state = state,
        onBack = onBack,
        onSave = null,
        onCommitBlock = { _, _, _ -> },
    )
}

@Preview(showBackground = true)
@Composable
private fun KnowledgeDocumentPreview() {
    MineChatTheme {
        val doc = EditorDocument.of("# 原文\n\n这是导入的文档。")
        KnowledgeDocumentContent(
            state = AdvancedEditorUiState(
                document = doc,
                title = "设定.md",
                loading = false,
                readOnly = true,
                lineCount = doc.lineCount,
                charCount = doc.length,
            ),
            onBack = {},
        )
    }
}
