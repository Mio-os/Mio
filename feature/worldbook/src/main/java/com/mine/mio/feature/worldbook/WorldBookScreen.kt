package com.mine.mio.feature.worldbook

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.WorldBook
import com.mine.mio.feature.worldbook.R
import com.mine.mio.feature.worldbook.component.WorldBookActionSheet
import com.mine.mio.feature.worldbook.component.WorldBookListHost
import org.koin.androidx.compose.koinViewModel

// 世界书列表页（全局共享库）；助手级单内置书由导航层直达详情页。
@Composable
fun WorldBookScreen(
    viewModel: WorldBookViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onBookClick: (WorldBook) -> Unit = {},
) {
    WorldBookListHost(
        viewModel = viewModel,
        onBookClick = onBookClick,
        onBack = onBack,
    )
}
// 列表页无状态骨架：只留弹层目标态与挂载顺序，菜单/删除确认内聚为私有子件。
@Composable
internal fun WorldBookScreenContent(
    uiState: WorldBookUiState,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onBookClick: (WorldBook) -> Unit,
    onExport: (String) -> Unit,
    onDelete: (String) -> Unit,
    // true = 嵌入页签（不套 SettingsPage 骨架，列表体自管滚动）。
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
            // 页签形态骨架不代管滚动：本件自建滚动 + 页签条避让（工作区容器同款）
            scrollable = true,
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
        contentScrollable = !uiState.loaded || uiState.books.isNotEmpty(),
    ) {
        WorldBookBody(
            uiState = uiState,
            onCreateClick = onCreateClick,
            onBookClick = onBookClick,
            onMore = { menuFor = it },
        )
    }
}

// 世界书列表体（无骨架，供独立页与「提示注入」页签共用）。
@Composable
fun WorldBookBody(
    uiState: WorldBookUiState,
    onCreateClick: () -> Unit,
    onBookClick: (WorldBook) -> Unit,
    onMore: (WorldBookListItem) -> Unit,
    // true = 页签形态：本件自建滚动 + 悬浮页签条底部避让；独立页由 SettingsPage 骨架滚。
    scrollable: Boolean = false,
) {
    if (!uiState.loaded) {
        com.mine.mio.core.designsystem.component.EntityCardSkeletonList(
            showSubtitle = false,
            scrollable = scrollable,
        )
    } else if (uiState.books.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.worldbook_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        // 卡片间距 spacingS：列表气泡间距比骨架默认分组间距紧一档。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (scrollable) {
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance)
                    } else {
                        Modifier
                    },
                ),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            uiState.books.forEach { book ->
                EntityCard(
                    title = book.name,
                    // 行点击携整书（fullBooks 现查现取）：详情页首帧兜底快照
                    onClick = { uiState.fullBooks.firstOrNull { it.id == book.id }?.let(onBookClick) },
                    onMore = { onMore(book) },
                )
            }
        }
    }
}

// 三点操作弹层：导出 / 删除。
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
            onDismiss() // 拉起文件选择器即收起弹层
        },
        onDelete = {
            onDeleteRequest(menuFor)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

// 删除确认弹窗（公共 ConfirmDeleteDialog）。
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
    MioTheme {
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
