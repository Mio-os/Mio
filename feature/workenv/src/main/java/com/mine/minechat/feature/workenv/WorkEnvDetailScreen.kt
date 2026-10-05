package com.mine.minechat.feature.workenv

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SegmentTabRow
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.feature.workenv.component.WorkEnvDetailDialogs
import com.mine.minechat.feature.workenv.component.WorkEnvFilePreviewSheet
import com.mine.minechat.feature.workenv.component.WorkEnvFilesTab
import com.mine.minechat.feature.workenv.component.WorkEnvSettingsTab
import com.mine.minechat.feature.workenv.component.rememberWorkEnvSafActions
import org.koin.androidx.compose.koinViewModel

/**
 * 工作环境详情页（薄壳）：名称输入（300ms 防抖落库）+「文件 / 设置」两页签。
 * 文件页签 = 面包屑目录下钻 + 条目预览 + SAF 多选导入（底部钮）；
 * 设置页签 = 基本信息 / 能力档案 / 导出 zip（两段式 SAF）+ 删除工作区。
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

/** 主件：SettingsTabsPage 骨架 + 挂载；头部拆 [WorkEnvDetailHeader]、页签分发拆 [WorkEnvDetailTabBody]
 *  （KnowledgeDetailScreen 同款拆法，守单 Composable 60 行门）。 */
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
    SettingsTabsPage(
        title = stringResource(R.string.workenv_detail_title),
        onBack = onBack,
        horizontalPadding = true,
        snackbarHost = { AppSnackbarHost(snackbarState) },
    ) {
        WorkEnvDetailHeader(uiState = uiState, onNameChange = onNameChange, onTabSelect = onTabSelect)
        val tabModifier = Modifier.weight(1f)
        WorkEnvDetailTabBody(
            uiState = uiState,
            tabModifier = tabModifier,
            onEntryClick = onEntryClick,
            onBreadcrumbClick = onBreadcrumbClick,
            onDeleteFileRequest = onDeleteFileRequest,
            onImportClick = onImportClick,
            onExportClick = onExportClick,
            onDeleteEnvRequest = onDeleteEnvRequest,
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

/** 头部：名称输入（300ms 防抖落库在 VM）+「文件 / 设置」两分段页签条。 */
@Composable
private fun WorkEnvDetailHeader(
    uiState: WorkEnvDetailUiState,
    onNameChange: (String) -> Unit,
    onTabSelect: (Int) -> Unit,
) {
    EditorTextField(
        label = stringResource(R.string.workenv_name_label),
        value = uiState.name,
        onValueChange = onNameChange,
        modifier = Modifier.padding(top = Dimens.spacingM),
    )
    SegmentTabRow(
        tabs = listOf(
            stringResource(R.string.workenv_tab_files),
            stringResource(R.string.workenv_tab_settings),
        ),
        selected = uiState.tab,
        onSelect = onTabSelect,
        modifier = Modifier.padding(vertical = Dimens.spacingM),
    )
}

/** 两页签分发：文件页签（面包屑列表 + 底部「导入文件」钮）/ 设置页签。 */
@Composable
private fun WorkEnvDetailTabBody(
    uiState: WorkEnvDetailUiState,
    tabModifier: Modifier,
    onEntryClick: (WorkEnvFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onDeleteFileRequest: (WorkEnvFileEntry) -> Unit,
    onImportClick: () -> Unit,
    onExportClick: () -> Unit,
    onDeleteEnvRequest: () -> Unit,
) {
    if (uiState.tab == 0) {
        WorkEnvFilesTab(
            breadcrumb = uiState.breadcrumb,
            entries = uiState.entries,
            onEntryClick = onEntryClick,
            onBreadcrumbClick = onBreadcrumbClick,
            onDeleteRequest = onDeleteFileRequest,
            modifier = tabModifier,
        )
        Button(
            onClick = onImportClick,
            modifier = Modifier.fillMaxWidth().padding(bottom = Dimens.spacingM),
        ) {
            Text(stringResource(R.string.workenv_import_files))
        }
    } else {
        WorkEnvSettingsTab(
            uiState = uiState,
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
