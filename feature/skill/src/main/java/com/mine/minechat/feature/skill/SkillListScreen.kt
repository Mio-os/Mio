package com.mine.minechat.feature.skill

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.SkillSummary
import com.mine.minechat.feature.skill.component.SkillCreateDialog
import org.koin.androidx.compose.koinViewModel

// 技能列表页薄壳：注入 + 收集 + 转交；右上角加号 → 创建新技能；卡片三点 → 删除
@Composable
fun SkillListScreen(
    viewModel: SkillListViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onSkillClick: (SkillSummary) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SkillListScreenContent(
        uiState = uiState,
        onBack = onBack,
        onSkillClick = onSkillClick,
        onCreateClick = viewModel::onCreateClick,
        onNameChange = viewModel::onNameChange,
        onDescriptionChange = viewModel::onDescriptionChange,
        onDialogDismiss = viewModel::onDialogDismiss,
        onCreateConfirm = viewModel::onCreateConfirm,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
    )
}

// 列表页主体：SettingsPage 骨架 + 顶栏加号 + 列表体 + 新建/删除弹窗
@Composable
private fun SkillListScreenContent(
    uiState: SkillListUiState,
    onBack: () -> Unit,
    onSkillClick: (SkillSummary) -> Unit,
    onCreateClick: () -> Unit,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteRequest: (SkillSummary) -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<SkillSummary?>(null) }
    SettingsPage(
        title = stringResource(R.string.skill_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.skill_create_title),
                )
            }
        },
        contentScrollable = uiState.summaries.isNotEmpty(),
    ) {
        SkillListBody(
            uiState = uiState,
            onSkillClick = onSkillClick,
            onMoreClick = { menuFor = it },
        )
    }
    menuFor?.let { target ->
        EntityActionSheet(
            title = target.name,
            avatarText = target.name,
            onDismiss = { menuFor = null },
            actions = listOf(
                SheetAction(
                    icon = AppIcons.Settings_Delete,
                    label = stringResource(R.string.skill_delete),
                    destructive = true,
                    onClick = {
                        onDeleteRequest(target)
                        menuFor = null
                    },
                ),
            ),
        )
    }
    SkillListDialogs(
        uiState = uiState,
        onNameChange = onNameChange,
        onDescriptionChange = onDescriptionChange,
        onDialogDismiss = onDialogDismiss,
        onCreateConfirm = onCreateConfirm,
        onDeleteConfirm = onDeleteConfirm,
    )
}

// 列表体：空态 / 技能卡列（副题 = 描述 + 文件数）
@Composable
private fun SkillListBody(
    uiState: SkillListUiState,
    onSkillClick: (SkillSummary) -> Unit,
    onMoreClick: (SkillSummary) -> Unit,
) {
    if (uiState.summaries.isEmpty()) {
        EmptyStateHint(
            text = stringResource(
                if (uiState.loading) R.string.skill_empty_loading else R.string.skill_empty,
            ),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            uiState.summaries.forEach { summary ->
                EntityCard(
                    title = summary.name,
                    subtitle = skillSubtitle(summary),
                    onClick = { onSkillClick(summary) },
                    onMore = { onMoreClick(summary) },
                )
            }
        }
    }
}

// 弹窗组：新建（名称 + 描述）+ 删除确认
@Composable
private fun SkillListDialogs(
    uiState: SkillListUiState,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    if (uiState.showCreateDialog) {
        SkillCreateDialog(
            name = uiState.createName,
            description = uiState.createDescription,
            canSubmit = uiState.canCreate,
            onNameChange = onNameChange,
            onDescriptionChange = onDescriptionChange,
            onDismiss = onDialogDismiss,
            onConfirm = onCreateConfirm,
        )
    }
    uiState.deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.skill_delete_title),
            message = stringResource(R.string.skill_delete_message, target.name),
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteConfirm,
        )
    }
}

// 副题行：描述 · N 个文件
@Composable
private fun skillSubtitle(summary: SkillSummary): String =
    "${summary.description} · ${stringResource(R.string.skill_summary_files, summary.fileCount)}"

@Preview(showBackground = true)
@Composable
private fun SkillListScreenEmptyPreview() {
    MineChatTheme {
        SkillListScreenContent(
            uiState = SkillListUiState(),
            onBack = {},
            onSkillClick = {},
            onCreateClick = {},
            onNameChange = {},
            onDescriptionChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SkillListScreenListPreview() {
    MineChatTheme {
        SkillListScreenContent(
            uiState = SkillListUiState(
                summaries = listOf(
                    SkillSummary(name = "写作风格", description = "统一中文技术文档行文", fileCount = 1, hasSkillMd = true, lastModifiedMillis = 0),
                    SkillSummary(name = "excel-formulas", description = "Excel 公式排错", fileCount = 3, hasSkillMd = true, lastModifiedMillis = 0),
                ),
            ),
            onBack = {},
            onSkillClick = {},
            onCreateClick = {},
            onNameChange = {},
            onDescriptionChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
