package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.SheetDetailPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import org.koin.androidx.compose.koinViewModel

/**
 * 记忆文件编辑页（整页路由宿主：全局 / 助手两级）：EditorTextField 四字段（文件名/描述/别名/正文）
 * + 保存直写（if_version=null 免校验；改名 = 重命名文件，同名冲突仓库层报可读错误）。
 *
 * 2026-10-27 用户令改版：**保存 = 标题栏右上角动作**（原底部 CardGroup 动作行退役）；
 * **底部说明（「推荐让 AI 替你记」）删除**——手工编辑是逃生口不需要布道；字节数保留显示。
 * 会话级编辑已改走弹窗内页 [MemoryFileEditSheetPage]（2026-10-27 用户令：禁止路由、点击继续向左）。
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
    LaunchedEffect(name, category, scope, assistantId, sessionId) {
        viewModel.load(name, category, scope, assistantId, sessionId)
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    SettingsPage(
        title = state.name.ifBlank { stringResource(R.string.memory_title) },
        onBack = onBack,
        topBarActions = { MemoryFileEditSaveAction(onSave = viewModel::save) },
    ) {
        MemoryFileEditFields(
            state = state,
            onNameChange = viewModel::onNameChange,
            onDescriptionChange = viewModel::onDescriptionChange,
            onAliasesChange = viewModel::onAliasesChange,
            onBodyChange = viewModel::onBodyChange,
        )
    }
}

/**
 * 记忆文件编辑页·**弹窗内页**（会话级；2026-10-27 用户令「禁止路由，点击之后继续向左」）：
 * 与整页版共用 [MemoryFileEditFields]，壳 = [SheetDetailPage]（整高动态撑高、键盘冻结视口）；
 * 保存同样在标题栏右上角。宿主链 = 配置弹窗 Memory 页点行 → 左滑进本页（app 薄壳注入）。
 */
@Composable
fun MemoryFileEditSheetPage(
    name: String,
    category: MemoryCategory,
    sessionId: String,
    viewModel: MemoryFileEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    LaunchedEffect(name, category, sessionId) {
        viewModel.load(name, category.name.lowercase(), "session", assistantId = "", sessionId = sessionId)
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    SheetDetailPage(
        title = state.name.ifBlank { stringResource(R.string.memory_title) },
        onBack = onBack,
        actions = { MemoryFileEditSaveAction(onSave = viewModel::save) },
    ) {
        MemoryFileEditFields(
            state = state,
            onNameChange = viewModel::onNameChange,
            onDescriptionChange = viewModel::onDescriptionChange,
            onAliasesChange = viewModel::onAliasesChange,
            onBodyChange = viewModel::onBodyChange,
        )
    }
}

/** 保存动作（标题栏右上角，两个宿主同款）：直写 + `saved` 态由字段区回显「已保存」。 */
@Composable
private fun RowScope.MemoryFileEditSaveAction(onSave: () -> Unit) {
    TextButton(onClick = onSave) {
        Text(stringResource(R.string.memory_edit_save))
    }
}

/** 字段区（两个宿主共用）：四输入框 + 字节数 / 错误 / 已保存回显。底部说明文案已删（2026-10-27 用户令）。 */
@Composable
private fun MemoryFileEditFields(
    state: MemoryFileEditViewModel.UiState,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onAliasesChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
) {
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
}

@Preview(showBackground = true)
@Composable
private fun MemoryFileEditPreview() {
    MineChatTheme {
        SettingsPage(
            title = "个人档案",
            onBack = {},
            topBarActions = { MemoryFileEditSaveAction(onSave = {}) },
        ) {
            MemoryFileEditFields(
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
            )
        }
    }
}
