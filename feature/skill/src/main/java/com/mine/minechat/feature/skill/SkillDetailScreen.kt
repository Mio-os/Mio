package com.mine.minechat.feature.skill

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.NewEntryDialog
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.SkillFileEntry
import org.koin.androidx.compose.koinViewModel

// 技能详情页薄壳：展示该技能的文件资产（目录级浏览），点文件进编辑页；右上「+」直开新建弹窗
@Composable
fun SkillDetailScreen(
    skillName: String,
    viewModel: SkillDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onOpenFile: (skillName: String, relPath: String) -> Unit = { _, _ -> },
) {
    LaunchedEffect(skillName) { viewModel.load(skillName) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SkillDetailScreenContent(
        uiState = uiState,
        onBack = onBack,
        onEntryClick = { entry ->
            if (entry.isDir) {
                viewModel.navigate(entry.relPath)
            } else {
                onOpenFile(skillName, entry.relPath)
            }
        },
        onNavigateUp = viewModel::navigateUp,
        onCreateEntry = viewModel::onCreateEntry,
        onDialogDismiss = viewModel::onDialogDismiss,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
    )
}

// 详情页主体：SettingsPage + 顶栏加号 + 路径行 + 条目列 + 新建/删除弹窗
@Composable
private fun SkillDetailScreenContent(
    uiState: SkillDetailUiState,
    onBack: () -> Unit,
    onEntryClick: (SkillFileEntry) -> Unit,
    onNavigateUp: () -> Unit,
    onCreateEntry: (name: String, isDirectory: Boolean) -> Unit,
    onDialogDismiss: () -> Unit,
    onDeleteRequest: (SkillFileEntry) -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<SkillFileEntry?>(null) }
    // 新建弹窗 = 页面局部态（对齐工作区格式：草稿住公共 NewEntryDialog 本件）
    var showCreateDialog by remember { mutableStateOf(false) }
    SettingsPage(
        title = uiState.skillName.ifBlank { stringResource(R.string.skill_title) },
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = { showCreateDialog = true }) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.skill_create_entry),
                )
            }
        },
        contentScrollable = uiState.entries.isNotEmpty(),
    ) {
        SkillDetailBody(
            uiState = uiState,
            onEntryClick = onEntryClick,
            onNavigateUp = onNavigateUp,
            onMoreClick = { menuFor = it },
        )
    }
    if (showCreateDialog) {
        NewEntryDialog(
            onConfirm = { name, isDirectory ->
                showCreateDialog = false
                onCreateEntry(name, isDirectory)
            },
            onDismiss = { showCreateDialog = false },
        )
    }
    menuFor?.let { target ->
        EntityActionSheet(
            title = target.name,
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
    uiState.deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.skill_delete_title),
            message = stringResource(R.string.skill_delete_entry_message, target.name),
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteConfirm,
        )
    }
}

// 条目体：路径行（子目录可回上级）+ 空态 / 文件资产卡列
@Composable
private fun SkillDetailBody(
    uiState: SkillDetailUiState,
    onEntryClick: (SkillFileEntry) -> Unit,
    onNavigateUp: () -> Unit,
    onMoreClick: (SkillFileEntry) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        SkillPathRow(
            path = uiState.currentPath,
            inSubFolder = uiState.inSubFolder,
            onNavigateUp = onNavigateUp,
        )
        if (uiState.entries.isEmpty()) {
            EmptyStateHint(
                text = stringResource(if (uiState.loading) R.string.skill_empty_loading else R.string.skill_empty_assets),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                uiState.entries.forEach { entry -> SkillEntryCard(entry, onEntryClick, onMoreClick) }
            }
        }
    }
}

// 路径行：子目录显示「← 返回上级」+ 当前路径
@Composable
private fun SkillPathRow(path: String, inSubFolder: Boolean, onNavigateUp: () -> Unit) {
    Column {
        if (inSubFolder) {
            TextButton(onClick = onNavigateUp) {
                Text(stringResource(R.string.skill_navigate_up))
            }
        }
        Text(
            text = path.ifBlank { stringResource(R.string.skill_root_path) },
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

// 单条资产卡：文件夹副题 = 「文件夹」；文件副题 = 字节数
@Composable
private fun SkillEntryCard(
    entry: SkillFileEntry,
    onEntryClick: (SkillFileEntry) -> Unit,
    onMoreClick: (SkillFileEntry) -> Unit,
) {
    EntityCard(
        title = entry.name,
        subtitle = if (entry.isDir) {
            stringResource(R.string.skill_entry_folder)
        } else {
            stringResource(R.string.skill_entry_file_bytes, entry.sizeBytes)
        },
        onClick = { onEntryClick(entry) },
        onMore = { onMoreClick(entry) },
    )
}

@Preview(showBackground = true)
@Composable
private fun SkillDetailScreenPreview() {
    MineChatTheme {
        SkillDetailScreenContent(
            uiState = SkillDetailUiState(
                skillName = "写作风格",
                currentPath = "references",
                entries = listOf(
                    SkillFileEntry(relPath = "references/风格对照.md", name = "风格对照.md", isDir = false, sizeBytes = 2048),
                ),
            ),
            onBack = {},
            onEntryClick = {},
            onNavigateUp = {},
            onCreateEntry = { _, _ -> },
            onDialogDismiss = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
