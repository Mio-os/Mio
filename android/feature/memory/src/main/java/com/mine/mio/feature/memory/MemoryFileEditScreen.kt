package com.mine.mio.feature.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import org.koin.androidx.compose.koinViewModel

// 记忆文件编辑页（整页路由宿主：全局/工作区两级）：四字段 + 保存直写（改名 = 重命名文件）。
// 保存 = 标题栏右上角动作；删除只走列表行三点（本页无删除入口）；
// fallback = 列表页快照（点击瞬间随路由送入），首帧即终态。
@Composable
fun MemoryFileEditScreen(
    name: String,
    category: String = "comprehensive",
    scope: String = "global",
    workspaceId: String = "",
    fallback: MemoryFile? = null,
    viewModel: MemoryFileEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM，首帧渲染即终态；load() 到场以库真值接管
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    LaunchedEffect(name, category, scope, workspaceId) {
        viewModel.load(name, category, scope, workspaceId)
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
            onPinnedChange = viewModel::onPinnedChange,
        )
    }
}

// 保存动作（标题栏右上角，两个宿主同款）
@Composable
private fun RowScope.MemoryFileEditSaveAction(onSave: () -> Unit) {
    MioTextButton(onClick = onSave) {
        Text(stringResource(R.string.memory_edit_save))
    }
}

// 字段区（两个宿主共用）：四输入框 + 常驻开关行（正文下方）+ 字节数 / 错误 / 已保存回显
@Composable
private fun MemoryFileEditFields(
    state: MemoryFileEditViewModel.UiState,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onAliasesChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onPinnedChange: (Boolean) -> Unit,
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
    MemoryFileEditPinRow(pinned = state.pinned, onPinnedChange = onPinnedChange)
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs), modifier = Modifier.padding(top = MaterialTheme.mioSpacing.xs)) {
        Text(
            text = stringResource(R.string.memory_edit_bytes, state.bytes),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.tertiary,
        )
        state.error?.let { error ->
            Text(
                text = error,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.danger,
            )
        }
        if (state.saved) {
            Text(
                text = stringResource(R.string.memory_edit_saved),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.link,
            )
        }
    }
}

// 常驻注入开关行（2026-11-10 自列表行尾移入）：标签 + 直接一个开关，开关即写库
@Composable
private fun MemoryFileEditPinRow(pinned: Boolean, onPinnedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = MaterialTheme.mioSpacing.xs),
    ) {
        Text(
            text = stringResource(R.string.memory_pin_switch),
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.weight(1f))
        MioSwitch(checked = pinned, onCheckedChange = onPinnedChange)
    }
}

@Preview(showBackground = true)
@Composable
private fun MemoryFileEditPreview() {
    MioTheme {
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
                    pinned = true,
                ),
                onNameChange = {},
                onDescriptionChange = {},
                onAliasesChange = {},
                onBodyChange = {},
                onPinnedChange = {},
            )
        }
    }
}
