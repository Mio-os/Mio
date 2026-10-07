package com.mine.minechat.feature.workenv

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.feature.workenv.component.WorkEnvDetailDialogs
import com.mine.minechat.feature.workenv.component.WorkEnvFileActionSheet
import com.mine.minechat.feature.workenv.component.WorkEnvFilePreviewSheet
import com.mine.minechat.feature.workenv.component.WorkEnvFilesTab
import com.mine.minechat.feature.workenv.component.WorkEnvSettingsTab
import com.mine.minechat.feature.workenv.component.rememberWorkEnvSafActions
import org.koin.androidx.compose.koinViewModel

/**
 * 工作环境详情页（薄壳）：「文件 / 设置」两页签；**「导入文件」= 顶栏右上「+」**
 * （topBarActions 仅文件页签显示，预设详情批二同款——2026-10-07 用户拍板；此前底部通栏钮
 * 〔与悬浮药丸 Z 轴重叠〕、面包屑行右侧钮两形态均即日退役）。
 * **名称 = 设置页签第一位（非顶部共享）+ 顶栏标题 = 实体名**（同日用户拍板「页面非共享 +
 * 对等页面标识」，预设批二 / 世界书详情先例补齐；改名时标题实时跟随，300ms 防抖落库在 VM）。
 * 文件页签 = 面包屑目录下钻 + 条目预览 + SAF 多选导入，条目三点 → 动作弹层（删除转确认，
 * EntityActionSheet 全项目唯一标准——2026-10-07 用户拍板收编直连捷径）；
 * 设置页签 = 名称 / 基本信息 / 能力档案 / 导出 zip（两段式 SAF）+ 删除工作区。
 * SAF launcher 接线拆在 [rememberWorkEnvSafActions]、两删除弹窗拆在 [WorkEnvDetailDialogs]。
 */
@Composable
fun WorkEnvDetailScreen(
    envId: String,
    onBack: () -> Unit = {},
    viewModel: WorkEnvDetailViewModel = koinViewModel(),
) {
    LaunchedEffect(envId) { viewModel.load(envId) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    val saf = rememberWorkEnvSafActions(
        snackbarState = snackbarState,
        onImportFiles = viewModel::onImportFiles,
        onExportPrepare = viewModel::onExportClick,
        onExportWrite = viewModel::writePendingExport,
    )
    WorkEnvDetailContent(
        uiState = uiState,
        snackbarState = snackbarState,
        onBack = onBack,
        onTabSelect = viewModel::onTabSelect,
        onNameChange = viewModel::onNameChange,
        onEntryClick = viewModel::onEntryClick,
        onBreadcrumbClick = viewModel::onBreadcrumbClick,
        onDialogDismiss = viewModel::onDialogDismiss,
        onDeleteFileRequest = viewModel::onDeleteFileRequest,
        onDeleteFileConfirm = viewModel::onDeleteFileConfirm,
        onImportClick = saf.launchImport,
        onExportClick = saf.launchExport,
        onDeleteEnvRequest = viewModel::onDeleteEnvRequest,
        onDeleteEnvConfirm = { viewModel.onDeleteEnvConfirm(onBack) },
    )
}

/** 主件：SettingsTabsPage 骨架 + 挂载；页签分发拆 [WorkEnvDetailTabBody]
 *  （KnowledgeDetailScreen 同款拆法，守单 Composable 60 行门）。顶部共享 Header（名称框）
 *  2026-10-07 退役——名称迁设置页签第一位，标题改实体名。 */
@Composable
private fun WorkEnvDetailContent(
    uiState: WorkEnvDetailUiState,
    snackbarState: AppSnackbarState,
    onBack: () -> Unit,
    onTabSelect: (Int) -> Unit,
    onNameChange: (String) -> Unit,
    onEntryClick: (WorkEnvFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onDialogDismiss: () -> Unit,
    onDeleteFileRequest: (WorkEnvFileEntry) -> Unit,
    onDeleteFileConfirm: () -> Unit,
    onImportClick: () -> Unit,
    onExportClick: () -> Unit,
    onDeleteEnvRequest: () -> Unit,
    onDeleteEnvConfirm: () -> Unit,
) {
    var fileMenuFor by remember { mutableStateOf<WorkEnvFileEntry?>(null) }
    SettingsTabsPage(
        title = uiState.name.ifBlank { stringResource(R.string.workenv_detail_title) },
        tabs = listOf(
            stringResource(R.string.workenv_tab_files),
            stringResource(R.string.workenv_tab_settings),
        ),
        selectedTab = uiState.tab,
        onTabSelect = onTabSelect,
        onBack = onBack,
        horizontalPadding = true,
        snackbarHost = { AppSnackbarHost(snackbarState) },
        topBarActions = {
            if (uiState.tab == 0) {
                IconButton(onClick = onImportClick) {
                    Icon(AppIcons.Add, contentDescription = stringResource(R.string.workenv_import_files))
                }
            }
        },
    ) {
        val tabModifier = Modifier
            .weight(1f)
            .padding(top = Dimens.spacingM)
        WorkEnvDetailTabBody(
            uiState = uiState,
            tabModifier = tabModifier,
            onEntryClick = onEntryClick,
            onBreadcrumbClick = onBreadcrumbClick,
            onEntryMore = { fileMenuFor = it },
            onNameChange = onNameChange,
            onExportClick = onExportClick,
            onDeleteEnvRequest = onDeleteEnvRequest,
        )
    }

    fileMenuFor?.let { entry ->
        WorkEnvFileActionSheet(
            entry = entry,
            onDelete = {
                onDeleteFileRequest(entry)
                fileMenuFor = null
            },
            onDismiss = { fileMenuFor = null },
        )
    }
    WorkEnvFilePreviewSheet(preview = uiState.preview, onDismiss = onDialogDismiss)
    WorkEnvDetailDialogs(
        uiState = uiState,
        onDialogDismiss = onDialogDismiss,
        onDeleteFileConfirm = onDeleteFileConfirm,
        onDeleteEnvConfirm = onDeleteEnvConfirm,
    )
}

/** 两页签分发：文件页签（面包屑 + 列表；导入入口在顶栏右上「+」，三点转动作弹层）/ 设置页签（名称第一位）。 */
@Composable
private fun WorkEnvDetailTabBody(
    uiState: WorkEnvDetailUiState,
    tabModifier: Modifier,
    onEntryClick: (WorkEnvFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onEntryMore: (WorkEnvFileEntry) -> Unit,
    onNameChange: (String) -> Unit,
    onExportClick: () -> Unit,
    onDeleteEnvRequest: () -> Unit,
) {
    if (uiState.tab == 0) {
        WorkEnvFilesTab(
            breadcrumb = uiState.breadcrumb,
            entries = uiState.entries,
            onEntryClick = onEntryClick,
            onBreadcrumbClick = onBreadcrumbClick,
            onEntryMore = onEntryMore,
            modifier = tabModifier,
        )
    } else {
        WorkEnvSettingsTab(
            uiState = uiState,
            onNameChange = onNameChange,
            onExportClick = onExportClick,
            onDeleteEnvClick = onDeleteEnvRequest,
            modifier = tabModifier,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvDetailContentPreview() {
    MineChatTheme {
        WorkEnvDetailContent(
            uiState = WorkEnvDetailUiState(
                envId = "env1",
                name = "测试区",
                entries = listOf(
                    WorkEnvFileEntry(name = "设定", relPath = "设定", isDirectory = true),
                    WorkEnvFileEntry(name = "大纲.md", relPath = "大纲.md", isDirectory = false, sizeBytes = 12 * 1024),
                ),
                stats = WorkEnvStats(fileCount = 2, totalBytes = 12 * 1024),
            ),
            snackbarState = rememberAppSnackbarState(),
            onBack = {},
            onTabSelect = {},
            onNameChange = {},
            onEntryClick = {},
            onBreadcrumbClick = {},
            onDialogDismiss = {},
            onDeleteFileRequest = {},
            onDeleteFileConfirm = {},
            onImportClick = {},
            onExportClick = {},
            onDeleteEnvRequest = {},
            onDeleteEnvConfirm = {},
        )
    }
}
