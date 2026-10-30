package com.mine.minechat.feature.worldbook

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import com.mine.minechat.feature.worldbook.component.WorldBookListHost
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
    WorldBookListHost(
        viewModel = viewModel,
        onBookClick = onBookClick,
        onBack = onBack,
    )
}
/**
 * 列表页无状态骨架：主件只留弹层目标态 + 挂载顺序；
 * 菜单弹层 / 删除确认各自内聚为私有子件。
 * 空态统一批：手搭 Scaffold 迁回 SettingsPage 骨架（提示条走全局单宿主（app 根层 AppSnackbarRoot），本页不再挂槽），
 * 空态改 EmptyStateHint 双轴居中（contentScrollable 随列表空/非空切换）。
 */
@Composable
internal fun WorldBookScreenContent(
    uiState: WorldBookUiState,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onBookClick: (String) -> Unit,
    onExport: (String) -> Unit,
    onDelete: (String) -> Unit,
    /** true = 嵌入页签（不套 SettingsPage 骨架，已自带滚动）。 */
    embedded: Boolean = false,
) {
    var menuFor by remember { mutableStateOf<WorldBookListItem?>(null) }
    var deleteFor by remember { mutableStateOf<WorldBookListItem?>(null) }

    if (embedded) {
        WorldBookBody(
            uiState = uiState,
            onCreateClick = onCreateClick,
            onBookClick = onBookClick,
            onMore = { menuFor = it },
        )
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
        return
    }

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
        contentScrollable = uiState.books.isNotEmpty(),
    ) {
        WorldBookBody(
            uiState = uiState,
            onCreateClick = onCreateClick,
            onBookClick = onBookClick,
            onMore = { menuFor = it },
        )
    }
}

/** 世界书列表体（无骨架，供独立页与「提示注入」页签共用）。 */
@Composable
fun WorldBookBody(
    uiState: WorldBookUiState,
    onCreateClick: () -> Unit,
    onBookClick: (String) -> Unit,
    onMore: (WorldBookListItem) -> Unit,
) {
    if (uiState.books.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.worldbook_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        // 卡片间距 spacingS（骨架默认档 spacingL 是分组间距，列表气泡间要紧一档）。
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            uiState.books.forEach { book ->
                EntityCard(
                    title = book.name,
                    onClick = { onBookClick(book.id) },
                    onMore = { onMore(book) },
                )
            }
        }
    }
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
            onBack = {},
            onCreateClick = {},
            onBookClick = {},
            onExport = {},
            onDelete = {},
        )
    }
}
