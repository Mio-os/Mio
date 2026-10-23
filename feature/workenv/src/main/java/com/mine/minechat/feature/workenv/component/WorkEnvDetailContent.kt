package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.layout.padding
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
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvDetailUiState

/**
 * 详情页无状态骨架（自 `WorkEnvDetailScreen` 拆出，守 Screen 200 行门）：套 [SettingsTabsPage]
 * （折叠顶栏 + 键盘 inset + snackbar 槽由骨架统一消费），「文件 / 设置」两页签分发拆
 * [WorkEnvDetailTabBody]，弹层挂载拆 [WorkEnvDetailOverlays]。
 * 「导入文件」入口 = 顶栏右上「+」（仅文件页签显示）；顶栏标题 = 实体名（改名实时跟随，
 * 300ms 防抖落库在 VM）；名称输入框住设置页签第一位。
 */
@Composable
internal fun WorkEnvDetailContent(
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
    onRootfsBindClick: () -> Unit,
    onRootfsBindSelect: (String) -> Unit,
) {
    // 条目三点动作弹层的目标（页面内 UI 局部态：只在「文件页签点三点」与「弹层自身」之间流转）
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
        topBarActions = { WorkEnvImportAction(visible = uiState.tab == 0, onClick = onImportClick) },
    ) { animatedTab ->
        WorkEnvDetailTabBody(
            uiState = uiState,
            tab = animatedTab,
            // 重复两页签的 weight(1f) + 顶距一次求值传入（页签内部各自滚动）
            tabModifier = Modifier
                .weight(1f)
                .padding(top = Dimens.spacingM),
            onEntryClick = onEntryClick,
            onBreadcrumbClick = onBreadcrumbClick,
            onEntryMore = { fileMenuFor = it },
            onNameChange = onNameChange,
            onRootfsBindClick = onRootfsBindClick,
            onExportClick = onExportClick,
            onDeleteEnvRequest = onDeleteEnvRequest,
        )
    }
    WorkEnvDetailOverlays(
        uiState = uiState,
        fileMenuFor = fileMenuFor,
        onFileMenuDismiss = { fileMenuFor = null },
        onDeleteFileRequest = onDeleteFileRequest,
        onDialogDismiss = onDialogDismiss,
        onDeleteFileConfirm = onDeleteFileConfirm,
        onDeleteEnvConfirm = onDeleteEnvConfirm,
        onRootfsBindSelect = onRootfsBindSelect,
    )
}

/** 顶栏右上「+」导入入口（仅文件页签显示）。 */
@Composable
private fun WorkEnvImportAction(visible: Boolean, onClick: () -> Unit) {
    if (visible) {
        IconButton(onClick = onClick) {
            Icon(AppIcons.Add, contentDescription = stringResource(R.string.workenv_import_files))
        }
    }
}

/** 两页签分发：文件页签（面包屑下钻 + 条目列表）/ 设置页签（名称 + 基本信息 + 能力档案 + 数据区）。 */
@Composable
private fun WorkEnvDetailTabBody(
    uiState: WorkEnvDetailUiState,
    /** 这一份内容对应的页签字号（动画期间离场副本拿旧值、进场副本拿新值）。 */
    tab: Int,
    tabModifier: Modifier,
    onEntryClick: (WorkEnvFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onEntryMore: (WorkEnvFileEntry) -> Unit,
    onNameChange: (String) -> Unit,
    onRootfsBindClick: () -> Unit,
    onExportClick: () -> Unit,
    onDeleteEnvRequest: () -> Unit,
) {
    if (tab == 0) {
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
            onRootfsBindClick = onRootfsBindClick,
            onExportClick = onExportClick,
            onDeleteEnvClick = onDeleteEnvRequest,
            modifier = tabModifier,
        )
    }
}

/** 页面弹层挂载：条目三点动作弹层（删除转确认）/ 文件预览 sheet / 两枚删除确认弹窗 / 容器绑定选择器（M3）。 */
@Composable
private fun WorkEnvDetailOverlays(
    uiState: WorkEnvDetailUiState,
    fileMenuFor: WorkEnvFileEntry?,
    onFileMenuDismiss: () -> Unit,
    onDeleteFileRequest: (WorkEnvFileEntry) -> Unit,
    onDialogDismiss: () -> Unit,
    onDeleteFileConfirm: () -> Unit,
    onDeleteEnvConfirm: () -> Unit,
    onRootfsBindSelect: (String) -> Unit,
) {
    fileMenuFor?.let { entry ->
        WorkEnvFileActionSheet(
            entry = entry,
            onDelete = {
                onDeleteFileRequest(entry)
                onFileMenuDismiss()
            },
            onDismiss = onFileMenuDismiss,
        )
    }
    WorkEnvFilePreviewSheet(preview = uiState.preview, onDismiss = onDialogDismiss)
    WorkEnvDetailDialogs(
        uiState = uiState,
        onDialogDismiss = onDialogDismiss,
        onDeleteFileConfirm = onDeleteFileConfirm,
        onDeleteEnvConfirm = onDeleteEnvConfirm,
    )
    if (uiState.showBindDialog) {
        ContainerBindDialog(
            rootfsId = uiState.rootfsId,
            containers = uiState.containers,
            onSelect = onRootfsBindSelect,
            onDismiss = onDialogDismiss,
        )
    }
}

/** 预览用的共享状态：两个页签预览只差 tab，条目/统计取同一份假数据。 */
private fun previewUiState(tab: Int) = WorkEnvDetailUiState(
    envId = "env1",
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
private fun WorkEnvDetailFilesTabPreview() {
    MineChatTheme {
        WorkEnvDetailContent(
            uiState = previewUiState(tab = 0),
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
            onRootfsBindClick = {},
            onRootfsBindSelect = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvDetailSettingsTabPreview() {
    MineChatTheme {
        WorkEnvDetailContent(
            uiState = previewUiState(tab = 1),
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
            onRootfsBindClick = {},
            onRootfsBindSelect = {},
        )
    }
}