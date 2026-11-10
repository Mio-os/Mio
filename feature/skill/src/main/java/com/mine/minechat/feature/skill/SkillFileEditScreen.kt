package com.mine.minechat.feature.skill

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import org.koin.androidx.compose.koinViewModel

// 技能文件编辑页：全文编辑 + 右上角保存；错误/已保存内联回显（超 1MB 文件给只读错误）
@Composable
fun SkillFileEditScreen(
    skillName: String,
    relPath: String,
    viewModel: SkillFileEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    LaunchedEffect(skillName, relPath) { viewModel.load(skillName, relPath) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsPage(
        title = relPath.substringAfterLast('/'),
        onBack = onBack,
        topBarActions = {
            SkillFileSaveAction(
                enabled = state.loaded && !state.saving,
                onSave = { viewModel.save(skillName, relPath) },
            )
        },
    ) {
        SkillFileEditBody(
            state = state,
            onContentChange = viewModel::onContentChange,
        )
    }
}

// 保存动作（标题栏右上角）
@Composable
private fun RowScope.SkillFileSaveAction(enabled: Boolean, onSave: () -> Unit) {
    TextButton(onClick = onSave, enabled = enabled) {
        Text(stringResource(R.string.skill_edit_save))
    }
}

// 编辑体：多行文本框 + 状态回显行
@Composable
private fun SkillFileEditBody(
    state: SkillFileEditViewModel.UiState,
    onContentChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // 直用 CursorFollowTextField（角色卡 CardField 同款）：min 12 起步、随内容长高到 30 行、
        // 到顶框内滚——EditorTextField 的 12 行硬帽装不下整文件编辑（恒定高度，2026-11-10 用户点名改）
        CursorFollowTextField(
            label = stringResource(R.string.skill_edit_content),
            value = state.content,
            onValueChange = onContentChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = 12,
            maxLines = 30,
        )
        Row(modifier = Modifier.padding(horizontal = 4.dp)) {
            state.error?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.danger,
                )
            }
            if (state.saved) {
                Text(
                    text = stringResource(R.string.skill_edit_saved),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.link,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SkillFileEditScreenPreview() {
    MineChatTheme {
        SettingsPage(title = "SKILL.md", onBack = {}) {
            SkillFileEditBody(
                state = SkillFileEditViewModel.UiState(content = "---\nname: 示例\n---\n正文", loaded = true),
                onContentChange = {},
            )
        }
    }
}
