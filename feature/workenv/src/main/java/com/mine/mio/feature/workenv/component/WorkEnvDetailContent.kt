package com.mine.mio.feature.workenv.component

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import com.mine.mio.core.designsystem.component.FileBrowser
import com.mine.mio.core.designsystem.component.NewEntryDialog
import com.mine.mio.core.designsystem.component.SegmentTabAction
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvStats
import com.mine.mio.feature.workenv.R
import com.mine.mio.feature.workenv.WorkEnvDetailUiState

// 详情页无状态骨架：SettingsTabsPage + 配置/文件两页签分发 + 弹层挂载。
// 底部药丸两侧动作圆随页签切换：配置页 = 详情/导出数据，文件页 = 返回上一级/新建。
@Composable
internal fun WorkEnvDetailContent(
    uiState: WorkEnvDetailUiState,
    onBack: () -> Unit,
    onTabSelect: (Int) -> Unit,
    onNameChange: (String) -> Unit,
    onEntryClick: (WorkEnvFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onNavigateUp: () -> Unit,
    onCreateEntry: (String, Boolean) -> Unit,
    onDialogDismiss: () -> Unit,
    onDeleteFileRequest: (WorkEnvFileEntry) -> Unit,
    onDeleteFileConfirm: () -> Unit,
    onImportClick: () -> Unit,
    onExportClick: () -> Unit,
    onInstallClick: () -> Unit,
    onReinstallClick: () -> Unit,
    onInstallUrlChange: (String) -> Unit,
    onInstallConfirm: () -> Unit,
    onMemoryClick: () -> Unit = {},
    extensionActions: WorkEnvExtensionActions = WorkEnvExtensionActions(),
) {
    // 页面内局部态：三点弹层目标 / 详情弹层 / 新建弹窗
    var fileMenuFor by remember { mutableStateOf<WorkEnvFileEntry?>(null) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showNewEntryDialog by remember { mutableStateOf(false) }
    SettingsTabsPage(
        title = uiState.name.ifBlank { stringResource(R.string.workenv_detail_title) },
        tabs = listOf(
            stringResource(R.string.workenv_tab_config),
            stringResource(R.string.workenv_tab_files),
        ),
        selectedTab = uiState.tab,
        onTabSelect = onTabSelect,
        onBack = onBack,
        topBarActions = { WorkEnvImportAction(visible = uiState.tab == 1, onClick = onImportClick) },
        bottomBarLeading = {
            if (uiState.tab == 0) {
                SegmentTabAction(
                    icon = AppIcons.Workenv_Info,
                    contentDescription = stringResource(R.string.workenv_action_info),
                    onClick = { showInfoSheet = true },
                )
            } else {
                SegmentTabAction(
                    icon = AppIcons.Back,
                    contentDescription = stringResource(R.string.workenv_action_navigate_up),
                    onClick = onNavigateUp,
                    // 容器根没有上一级：圆保留而禁用，不闪藏避免布局跳
                    enabled = !uiState.atContainerRoot,
                )
            }
        },
        bottomBarTrailing = {
            if (uiState.tab == 0) {
                SegmentTabAction(
                    // 分享图标 = Web「用其他应用打开」同款（Open_External）
                    icon = AppIcons.Open_External,
                    contentDescription = stringResource(R.string.workenv_action_export),
                    onClick = onExportClick,
                )
            } else {
                SegmentTabAction(
                    icon = AppIcons.Add,
                    contentDescription = stringResource(R.string.workenv_action_new),
                    onClick = { showNewEntryDialog = true },
                )
            }
        },
    ) { animatedTab ->
        WorkEnvDetailTabBody(
            uiState = uiState,
            tab = animatedTab,
            // 重复两页签的 weight(1f) + 顶距一次求值传入（页签内部各自滚动）；
            // 骨架无框：水平边距自管
            tabModifier = Modifier
                .weight(1f)
                .padding(horizontal = Dimens.pageSideInset),
            onEntryClick = onEntryClick,
            onBreadcrumbClick = onBreadcrumbClick,
            onEntryMore = { fileMenuFor = it },
            onNameChange = onNameChange,
            onInstallClick = onInstallClick,
            onReinstallClick = onReinstallClick,
            onMemoryClick = onMemoryClick,
            extensionActions = extensionActions,
        )
    }
    if (showInfoSheet) {
        WorkEnvInfoSheet(uiState = uiState, onDismiss = { showInfoSheet = false })
    }
    if (showNewEntryDialog) {
        NewEntryDialog(
            onConfirm = { name, isDirectory ->
                showNewEntryDialog = false
                onCreateEntry(name, isDirectory)
            },
            onDismiss = { showNewEntryDialog = false },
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
    )
    if (uiState.showInstallDialog) {
        WorkEnvContainerInstallDialog(
            isReinstall = uiState.installIsReinstall,
            url = uiState.installUrl,
            onUrlChange = onInstallUrlChange,
            onConfirm = onInstallConfirm,
            onDismiss = onDialogDismiss,
        )
    }
}

// 顶栏右上「导入」入口（仅文件页签显示；图标 = 导入，与右下「新建」加号区分）。
@Composable
private fun WorkEnvImportAction(visible: Boolean, onClick: () -> Unit) {
    if (visible) {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = AppIcons.Workenv_Import,
                contentDescription = stringResource(R.string.workenv_import_files),
                modifier = Modifier.size(Dimens.iconMedium),
            )
        }
    }
}

// 两页签分发：配置 / 文件。
@Composable
private fun WorkEnvDetailTabBody(
    uiState: WorkEnvDetailUiState,
    // 该内容对应的页签字号（动画期间离/进场副本各拿旧/新值）。
    tab: Int,
    tabModifier: Modifier,
    onEntryClick: (WorkEnvFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onEntryMore: (WorkEnvFileEntry) -> Unit,
    onNameChange: (String) -> Unit,
    onInstallClick: () -> Unit,
    onReinstallClick: () -> Unit,
    onMemoryClick: () -> Unit = {},
    extensionActions: WorkEnvExtensionActions = WorkEnvExtensionActions(),
) {
    when (tab) {
        0 -> WorkEnvConfigTab(
            uiState = uiState,
            onNameChange = onNameChange,
            onInstallClick = onInstallClick,
            onReinstallClick = onReinstallClick,
            onMemoryClick = onMemoryClick,
            modifier = tabModifier,
            extensionActions = extensionActions,
        )
        else -> com.mine.mio.core.designsystem.component.LoadableContent(
            loaded = uiState.entriesLoaded,
            modifier = tabModifier,
            placeholder = { com.mine.mio.core.designsystem.component.EntityCardSkeletonList(scrollable = true) },
        ) {
            FileBrowser(
                rootLabel = "/",
                breadcrumb = uiState.breadcrumb,
                entries = uiState.entries,
                entryName = WorkEnvFileEntry::name,
                entrySizeBytes = { if (it.isDirectory) null else it.sizeBytes },
                emptyText = stringResource(R.string.workenv_files_empty),
                onEntryClick = onEntryClick,
                onBreadcrumbClick = onBreadcrumbClick,
                onEntryMore = onEntryMore,
                modifier = tabModifier,
                listBottomPadding = Dimens.segmentTabClearance,
            )
        }
    }
}

// 预览用的共享假数据状态。
private fun previewUiState(tab: Int) = WorkEnvDetailUiState(
    envId = "env1",
    entriesLoaded = true,
    name = "测试区",
    tab = tab,
    entries = listOf(
        WorkEnvFileEntry(name = "设定", relPath = "设定", isDirectory = true),
        WorkEnvFileEntry(name = "大纲.md", relPath = "大纲.md", isDirectory = false, sizeBytes = 12 * 1024),
    ),
    stats = WorkEnvStats(fileCount = 2, totalBytes = 12 * 1024),
)

@Preview(showBackground = true)
@Composable
private fun WorkEnvDetailConfigTabPreview() {
    MioTheme {
        WorkEnvDetailContent(
            uiState = previewUiState(tab = 0),
            onBack = {},
            onTabSelect = {},
            onNameChange = {},
            onEntryClick = {},
            onBreadcrumbClick = {},
            onNavigateUp = {},
            onCreateEntry = { _, _ -> },
            onDialogDismiss = {},
            onDeleteFileRequest = {},
            onDeleteFileConfirm = {},
            onImportClick = {},
            onExportClick = {},
            onInstallClick = {},
            onReinstallClick = {},
            onInstallUrlChange = {},
            onInstallConfirm = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvDetailFilesTabPreview() {
    MioTheme {
        WorkEnvDetailContent(
            uiState = previewUiState(tab = 1),
            onBack = {},
            onTabSelect = {},
            onNameChange = {},
            onEntryClick = {},
            onBreadcrumbClick = {},
            onNavigateUp = {},
            onCreateEntry = { _, _ -> },
            onDialogDismiss = {},
            onDeleteFileRequest = {},
            onDeleteFileConfirm = {},
            onImportClick = {},
            onExportClick = {},
            onInstallClick = {},
            onReinstallClick = {},
            onInstallUrlChange = {},
            onInstallConfirm = {},
        )
    }
}
