package com.mine.minechat.feature.worldbook

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.worldbook.R
import com.mine.minechat.feature.worldbook.component.WorldBookActionSheet
import com.mine.minechat.feature.worldbook.component.WorldBookCreateDialogHost
import org.koin.androidx.compose.koinViewModel

/**
 * 世界书列表页（纯全局共享库）。助手级世界书为单内置书——导航层 ensurePrivateBook
 * 后直达 [WorldBookDetailScreen]，不再有私有书列表分支。
 * 导入成功/失败均走底部提示条（读取/解析失败由弹窗宿主 onImportFailed 告知，
 * 映射/落库结果由 VM 经结果回调回传），与预设列表页同款交互。
 */
@Composable
fun WorldBookScreen(
    viewModel: WorldBookViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onBookClick: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarState = rememberAppSnackbarState()

    var showCreateDialog by remember { mutableStateOf(false) }

    // 书导出两段式（同预设模板）：VM 序列化暂存 → CreateDocument 拉起 SAF → 回调写入；
    // 成功/失败双回音（成功 Notice / 失败 Error 竖条，2026-10-02 回音统一）
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val ok = runCatching { viewModel.writePendingExport(context.contentResolver, uri) }
                .getOrDefault(false)
            if (ok) {
                snackbarState.show(context.getString(R.string.worldbook_export_success))
            } else {
                snackbarState.show(context.getString(R.string.worldbook_export_failed), AppSnackbarType.Error)
            }
        }
    }

    WorldBookScreenContent(
        uiState = uiState,
        snackbarState = snackbarState,
        onBack = onBack,
        onCreateClick = { showCreateDialog = true },
        onBookClick = onBookClick,
        onExport = { id ->
            viewModel.onExport(id) { fileName -> exportLauncher.launch(fileName) }
        },
        onDelete = viewModel::onDelete,
    )

    // 名称草稿与文件选择器由 Host 自持（与 PresetScreen 同款），Screen 只持布尔
    WorldBookCreateDialogHost(
        visible = showCreateDialog,
        onDismiss = { showCreateDialog = false },
        onCreate = { name -> viewModel.onCreate(name) { onBookClick(it) } },
        onImport = { root, fallbackName ->
            viewModel.onImport(root, fallbackName) { ok ->
                snackbarState.show(
                    context.getString(
                        if (ok) R.string.worldbook_import_success else R.string.worldbook_import_failed,
                    ),
                    if (ok) AppSnackbarType.Success else AppSnackbarType.Error,
                )
            }
        },
        onImportFailed = {
            snackbarState.show(context.getString(R.string.worldbook_import_failed), AppSnackbarType.Error)
        },
    )
}

/**
 * 列表页无状态骨架（2026-09-26 ④ A批拆包）：主件只留弹层目标态 + 挂载顺序；
 * 菜单弹层 / 删除确认各自内聚为私有子件。
 * 2026-10-02 空态统一批：手搭 Scaffold 迁回 SettingsPage 骨架（吃新增 snackbarHost 槽），
 * 空态改 EmptyStateHint 双轴居中（contentScrollable 随列表空/非空切换）。
 */
@Composable
private fun WorldBookScreenContent(
    uiState: WorldBookUiState,
    snackbarState: AppSnackbarState,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onBookClick: (String) -> Unit,
    onExport: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var menuFor by remember { mutableStateOf<WorldBookListItem?>(null) }
    var deleteFor by remember { mutableStateOf<WorldBookListItem?>(null) }

    SettingsPage(
        title = stringResource(R.string.worldbook_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.worldbook_create),
                )
            }
        },
        snackbarHost = { AppSnackbarHost(snackbarState) },
        contentScrollable = uiState.books.isNotEmpty(),
    ) {
        if (uiState.books.isEmpty()) {
            EmptyStateHint(
                text = stringResource(R.string.worldbook_empty),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // 卡片间距 spacingS（骨架默认档 spacingL 是分组间距，列表气泡间要紧一档）
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                uiState.books.forEach { book ->
                    EntityCard(
                        title = book.name,
                        onClick = { onBookClick(book.id) },
                        onMore = { menuFor = book },
                    )
                }
            }
        }
    }

    WorldBookMenuSheet(
        menuFor = menuFor,
        onExport = onExport,
        onDeleteRequest = { deleteFor = it },
        onDismiss = { menuFor = null },
    )
    WorldBookDeleteDialog(
        deleteFor = deleteFor,
        onDismiss = { deleteFor = null },
        onDelete = onDelete,
    )
}

/** 三点操作弹层：导出 / 删除（导出拉起 SAF 即收起；删除转确认弹窗）。 */
@Composable
private fun WorldBookMenuSheet(
    menuFor: WorldBookListItem?,
    onExport: (String) -> Unit,
    onDeleteRequest: (WorldBookListItem) -> Unit,
    onDismiss: () -> Unit,
) {
    menuFor ?: return
    WorldBookActionSheet(
        book = menuFor,
        onExport = {
            onExport(menuFor.id)
            onDismiss() // 拉起文件选择器即收起弹层（同预设）
        },
        onDelete = {
            onDeleteRequest(menuFor)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** 删除确认弹窗（公共 ConfirmDeleteDialog）。 */
@Composable
private fun WorldBookDeleteDialog(
    deleteFor: WorldBookListItem?,
    onDismiss: () -> Unit,
    onDelete: (String) -> Unit,
) {
    deleteFor ?: return
    ConfirmDeleteDialog(
        title = stringResource(R.string.worldbook_delete_title),
        message = stringResource(R.string.worldbook_delete_message, deleteFor.name),
        onDismiss = onDismiss,
        onConfirm = {
            onDelete(deleteFor.id)
            onDismiss()
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun WorldBookScreenPreview() {
    MineChatTheme {
        WorldBookScreenContent(
            uiState = WorldBookUiState(
                books = listOf(
                    WorldBookListItem("w1", "主线设定集"),
                    WorldBookListItem("w2", "世界观补全"),
                ),
            ),
            snackbarState = rememberAppSnackbarState(),
            onBack = {},
            onCreateClick = {},
            onBookClick = {},
            onExport = {},
            onDelete = {},
        )
    }
}
