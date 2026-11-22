package com.mine.minechat.feature.skill

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.editor.doc.EditorDocument
import com.mine.minechat.core.editor.format.FileKindResolver
import com.mine.minechat.core.editor.ui.AdvancedEditorPage
import com.mine.minechat.core.editor.ui.AdvancedEditorUiState
import org.koin.androidx.compose.koinViewModel

// 技能文件编辑页薄壳：点开技能文件直接进入全局高级文本编辑器（与工作区文件编辑页同款）。
@Composable
fun SkillFileEditScreen(
    skillName: String,
    relPath: String,
    viewModel: SkillFileEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    LaunchedEffect(skillName, relPath) { viewModel.load(skillName, relPath) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    AdvancedEditorPage(
        state = state,
        onBack = onBack,
        onSave = { viewModel.save(skillName) },
        onCommitBlock = viewModel::onCommitBlock,
        onSnackbarConsumed = viewModel::onSnackbarConsumed,
    )
}

@Preview(showBackground = true)
@Composable
private fun SkillFileEditScreenPreview() {
    val doc = EditorDocument.of("---\nname: 示例\n---\n正文")
    MineChatTheme {
        AdvancedEditorPage(
            state = AdvancedEditorUiState(
                loading = false,
                document = doc,
                title = "SKILL.md",
                relPath = "SKILL.md",
                kind = FileKindResolver.resolve("SKILL.md"),
                encodingName = "UTF-8",
                lineCount = doc.lineCount,
                charCount = doc.length,
            ),
            onBack = {},
            onSave = {},
            onCommitBlock = { _, _, _ -> },
            onSnackbarConsumed = {},
        )
    }
}
