package com.mine.mio.feature.skill

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.FileBrowser
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.NewEntryDialog
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.SkillFileEntry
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
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(uiState.error) {
        uiState.error?.let { message ->
            snackbarState.show(message, AppSnackbarType.Error)
        }
    }
    // 子目录系统返回逐级回上一级；仅在栈顶前台页生效，避免转场期间抢走手势。
    BackHandler(enabled = LocalNavForeground.current && uiState.breadcrumb.isNotEmpty()) {
        viewModel.onBreadcrumbClick(uiState.breadcrumb.size - 2)
    }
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
        onBreadcrumbClick = viewModel::onBreadcrumbClick,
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
    onBreadcrumbClick: (Int) -> Unit,
    onCreateEntry: (name: String, isDirectory: Boolean) -> Unit,
    onDialogDismiss: () -> Unit,
    onDeleteRequest: (SkillFileEntry) -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<SkillFileEntry?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    SettingsPage(
        title = uiState.skillName.ifBlank { stringResource(R.string.skill_title) },
        onBack = onBack,
        topBarActions = {
            MioIconButton(onClick = { showCreateDialog = true }) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                    contentDescription = stringResource(R.string.skill_create_entry),
                )
            }
        },
        contentScrollable = false,
    ) {
        SkillDetailBody(
            uiState = uiState,
            onEntryClick = onEntryClick,
            onBreadcrumbClick = onBreadcrumbClick,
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
                    icon = LocalMioIconPack.current.resolve(MioIconKey.Delete),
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
    SkillDeleteDialog(uiState.deleteTarget, onDialogDismiss, onDeleteConfirm)
}

@Composable
private fun SkillDeleteDialog(
    target: SkillFileEntry?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (target != null) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.skill_delete_title),
            message = stringResource(R.string.skill_delete_entry_message, target.name),
            onDismiss = onDismiss,
            onConfirm = onConfirm,
        )
    }
}

@Composable
private fun SkillDetailBody(
    uiState: SkillDetailUiState,
    onEntryClick: (SkillFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onMoreClick: (SkillFileEntry) -> Unit,
) {
    com.mine.mio.core.designsystem.component.LoadableContent(
        loaded = !uiState.loading,
        modifier = Modifier.fillMaxSize(),
        placeholder = { com.mine.mio.core.designsystem.component.EntityCardSkeletonList(scrollable = true) },
    ) {
        val emptyText = when {
            uiState.error != null -> uiState.error
            uiState.currentPath.isNotEmpty() -> stringResource(R.string.skill_empty_folder)
            else -> stringResource(R.string.skill_empty_assets)
        }
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            if (uiState.error != null && uiState.entries.isNotEmpty()) {
                Text(
                    text = uiState.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.styleColors.colorScheme.error,
                    modifier = Modifier.padding(horizontal = Dimens.spacingS),
                )
            }
            FileBrowser(
                rootLabel = uiState.skillName.ifBlank { stringResource(R.string.skill_root_path) },
                breadcrumb = uiState.breadcrumb,
                entries = uiState.entries,
                entryName = SkillFileEntry::name,
                entrySizeBytes = { if (it.isDir) null else it.sizeBytes },
                emptyText = emptyText,
                onBreadcrumbClick = onBreadcrumbClick,
                onEntryClick = onEntryClick,
                onEntryMore = onMoreClick,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SkillDetailScreenPreview() {
    MioTheme {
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
            onBreadcrumbClick = {},
            onCreateEntry = { _, _ -> },
            onDialogDismiss = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
