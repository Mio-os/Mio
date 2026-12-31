package com.mine.mio.feature.container.component

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.FileBrowser
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.NewEntryDialog
import com.mine.mio.core.designsystem.component.SegmentTabAction
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.model.ContainerStats
import com.mine.mio.feature.container.R
import com.mine.mio.feature.container.ContainerDetailUiState
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioIcons

// 详情页无状态骨架：SettingsTabsPage + 配置/文件两页签分发 + 弹层挂载。
// 底部药丸两侧动作圆随页签切换：配置页 = 详情/导出数据，文件页 = 返回上一级/新建。
@Composable
internal fun ContainerDetailContent(
    uiState: ContainerDetailUiState,
    onBack: () -> Unit,
    onTabSelect: (Int) -> Unit,
    onNameChange: (String) -> Unit,
    onEntryClick: (ContainerFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onNavigateUp: () -> Unit,
    onCreateEntry: (String, Boolean) -> Unit,
    onDialogDismiss: () -> Unit,
    onDeleteFileRequest: (ContainerFileEntry) -> Unit,
    onDeleteFileConfirm: () -> Unit,
    onImportClick: () -> Unit,
    onExportClick: () -> Unit,
    onInstallClick: () -> Unit = {},
    onReinstallClick: () -> Unit = {},
    onInstallUrlChange: (String) -> Unit = {},
    onInstallConfirm: () -> Unit = {},
) {
    val iconPack = LocalMioIconPack.current
    // 页面内局部态：三点弹层目标 / 详情弹层 / 新建弹窗
    var fileMenuFor by remember { mutableStateOf<ContainerFileEntry?>(null) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showNewEntryDialog by remember { mutableStateOf(false) }
    SettingsTabsPage(
        title = uiState.name.ifBlank { stringResource(R.string.container_detail_title) },
        tabs = listOf(
            stringResource(R.string.container_tab_config),
            stringResource(R.string.container_tab_files),
        ),
        selectedTab = uiState.tab,
        onTabSelect = onTabSelect,
        onBack = onBack,
        topBarActions = { ContainerImportAction(visible = uiState.tab == 1, onClick = onImportClick) },
        bottomBarLeading = {
            if (uiState.tab == 0) {
                SegmentTabAction(
                    icon = iconPack.resolve(MioIconKey.Info),
                    contentDescription = stringResource(R.string.container_action_info),
                    onClick = { showInfoSheet = true },
                )
            } else {
                SegmentTabAction(
                    icon = iconPack.resolve(MioIconKey.Back),
                    contentDescription = stringResource(R.string.container_action_navigate_up),
                    onClick = onNavigateUp,
                    // 容器根没有上一级：圆保留而禁用，不闪藏避免布局跳
                    enabled = !uiState.atContainerRoot,
                )
            }
        },
        bottomBarTrailing = {
            if (uiState.tab == 0) {
                SegmentTabAction(
                    // 分享图标 = Web「用其他应用打开」同款（OpenExternal）
                    icon = iconPack.resolve(MioIconKey.OpenExternal),
                    contentDescription = stringResource(R.string.container_action_export),
                    onClick = onExportClick,
                )
            } else {
                SegmentTabAction(
                    icon = iconPack.resolve(MioIconKey.Add),
                    contentDescription = stringResource(R.string.container_action_new),
                    onClick = { showNewEntryDialog = true },
                )
            }
        },
    ) { animatedTab ->
        ContainerDetailTabBody(
            uiState = uiState,
            tab = animatedTab,
            // 重复两页签的 weight(1f) + 顶距一次求值传入（页签内部各自滚动）；
            // 骨架无框：水平边距自管
            tabModifier = Modifier
                .weight(1f)
                .padding(horizontal = MaterialTheme.mioBaselines.pageSideInset),
            onEntryClick = onEntryClick,
            onBreadcrumbClick = onBreadcrumbClick,
            onEntryMore = { fileMenuFor = it },
            onNameChange = onNameChange,
            onInstallClick = onInstallClick,
            onReinstallClick = onReinstallClick,
        )
    }
    if (showInfoSheet) {
        ContainerInfoSheet(uiState = uiState, onDismiss = { showInfoSheet = false })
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
        ContainerFileActionSheet(
            entry = entry,
            onDelete = {
                onDeleteFileRequest(entry)
                fileMenuFor = null
            },
            onDismiss = { fileMenuFor = null },
        )
    }
    ContainerFilePreviewSheet(preview = uiState.preview, onDismiss = onDialogDismiss)
    ContainerDetailDialogs(
        uiState = uiState,
        onDialogDismiss = onDialogDismiss,
        onDeleteFileConfirm = onDeleteFileConfirm,
        onInstallUrlChange = onInstallUrlChange,
        onInstallConfirm = onInstallConfirm,
    )
}

// 顶栏右上「导入」入口（仅文件页签显示；图标 = 导入，与右下「新建」加号区分）。
@Composable
private fun ContainerImportAction(visible: Boolean, onClick: () -> Unit) {
    if (visible) {
        MioIconButton(onClick = onClick) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.ContainerImport),
                contentDescription = stringResource(R.string.container_import_files),
                modifier = Modifier.size(MaterialTheme.mioIcons.lg),
            )
        }
    }
}

// 两页签分发：配置 / 文件。
@Composable
private fun ContainerDetailTabBody(
    uiState: ContainerDetailUiState,
    // 该内容对应的页签字号（动画期间离/进场副本各拿旧/新值）。
    tab: Int,
    tabModifier: Modifier,
    onEntryClick: (ContainerFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onEntryMore: (ContainerFileEntry) -> Unit,
    onNameChange: (String) -> Unit,
    onInstallClick: () -> Unit = {},
    onReinstallClick: () -> Unit = {},
) {
    when (tab) {
        0 -> ContainerConfigTab(
            uiState = uiState,
            onNameChange = onNameChange,
            onInstallClick = onInstallClick,
            onReinstallClick = onReinstallClick,
            modifier = tabModifier,
        )
        else -> com.mine.mio.core.designsystem.component.LoadableContent(
            loaded = uiState.entriesLoaded,
            modifier = tabModifier,
            placeholder = { com.mine.mio.core.designsystem.component.EntityCardSkeletonList(scrollable = true) },
        ) {
            val emptyText = if (uiState.capability?.supportsContainer == true && !uiState.containerReady) {
                stringResource(R.string.container_files_container_not_installed)
            } else {
                stringResource(R.string.container_files_empty)
            }
            FileBrowser(
                rootLabel = "/",
                breadcrumb = uiState.breadcrumb,
                entries = uiState.entries,
                entryName = ContainerFileEntry::name,
                entrySizeBytes = { if (it.isDirectory) null else it.sizeBytes },
                emptyText = emptyText,
                onEntryClick = onEntryClick,
                onBreadcrumbClick = onBreadcrumbClick,
                onEntryMore = onEntryMore,
                modifier = tabModifier,
                listBottomPadding = MaterialTheme.mioBaselines.segmentTabClearance,
            )
        }
    }
}

// 预览用的共享假数据状态。
private fun previewUiState(tab: Int) = ContainerDetailUiState(
    envId = "env1",
    entriesLoaded = true,
    name = "测试区",
    tab = tab,
    entries = listOf(
        ContainerFileEntry(name = "设定", relPath = "设定", isDirectory = true),
        ContainerFileEntry(name = "大纲.md", relPath = "大纲.md", isDirectory = false, sizeBytes = 12 * 1024),
    ),
    stats = ContainerStats(fileCount = 2, totalBytes = 12 * 1024),
)

@Preview(showBackground = true)
@Composable
private fun ContainerDetailConfigTabPreview() {
    MioTheme {
        ContainerDetailContent(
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
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerDetailFilesTabPreview() {
    MioTheme {
        ContainerDetailContent(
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
        )
    }
}
