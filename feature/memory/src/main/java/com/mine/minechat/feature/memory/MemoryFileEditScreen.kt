package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import org.koin.androidx.compose.koinViewModel

/**
 * 记忆文件编辑页：EditorTextField 四字段（文件名/描述/别名/正文）+ 保存直写
 * （if_version=null 免校验；改名 = 重命名文件，同名冲突仓库层报可读错误）
 * + 字节数提示 + 「推荐让 AI 替你记」警示文案（rikkahub 理念：手工编辑是逃生口不是主通道，结构化提炼交给沉淀）。
 */
@Composable
fun MemoryFileEditScreen(
    name: String,
    category: String = "comprehensive",
    scope: String = "global",
    assistantId: String = "",
    sessionId: String = "",
    viewModel: MemoryFileEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    LaunchedEffect(name, category, scope, assistantId, sessionId) { viewModel.load(name, category, scope, assistantId, sessionId) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    MemoryFileEditScreenContent(
        state = state,
        onNameChange = viewModel::onNameChange,
        onDescriptionChange = viewModel::onDescriptionChange,
        onAliasesChange = viewModel::onAliasesChange,
        onBodyChange = viewModel::onBodyChange,
        onSave = viewModel::save,
        onBack = onBack,
    )
}

@Composable
private fun MemoryFileEditScreenContent(
    state: MemoryFileEditViewModel.UiState,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onAliasesChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
) {
    SettingsPage(title = state.name.ifBlank { stringResource(R.string.memory_title) }, onBack = onBack) {
        EditorTextField(
            label = stringResource(R.string.memory_edit_name),
            value = state.name,
            onValueChange = onNameChange,
            modifier = Modifier.fillMaxWidth(),
        )
        EditorTextField(
            label = stringResource(R.string.memory_edit_description),
            value = state.description,
            onValueChange = onDescriptionChange,
            modifier = Modifier.fillMaxWidth(),
        )
        EditorTextField(
            label = stringResource(R.string.memory_edit_aliases),
            value = state.aliases,
            onValueChange = onAliasesChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = stringResource(R.string.memory_edit_aliases_hint),
        )
        EditorTextField(
            label = stringResource(R.string.memory_edit_body),
            value = state.body,
            onValueChange = onBodyChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = 6,
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
            Text(
                text = stringResource(R.string.memory_edit_bytes, state.bytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
            Text(
                text = stringResource(R.string.memory_edit_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
            state.error?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.saved) {
                Text(
                    text = stringResource(R.string.memory_edit_saved),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        // 保存行（动作位）：CardGroup 无标题气泡，与各设置编辑页动作行同款
        CardGroup {
            item(
                onClick = onSave,
                headlineContent = { Text(stringResource(R.string.memory_edit_save)) },
                supportingContent = { Text(stringResource(R.string.memory_edit_save_desc)) },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MemoryFileEditPreview() {
    MineChatTheme {
        MemoryFileEditScreenContent(
            state = MemoryFileEditViewModel.UiState(
                loaded = true,
                name = "个人档案",
                description = "基本情况",
                aliases = "档案, 个人信息",
                body = MemoryFile(
                    category = MemoryCategory.PROFILE,
                    name = "个人档案",
                    content = "---\nname: 个人档案\n---\n\n- 不吃香菜",
                    updatedAt = 0,
                ).body,
                bytes = 96,
            ),
            onNameChange = {},
            onDescriptionChange = {},
            onAliasesChange = {},
            onBodyChange = {},
            onSave = {},
            onBack = {},
        )
    }
}
