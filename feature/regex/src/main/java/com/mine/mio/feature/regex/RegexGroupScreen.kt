package com.mine.mio.feature.regex

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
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
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.feature.regex.component.RegexGroupActionSheet
import com.mine.mio.feature.regex.component.RegexGroupListHost
import com.mine.mio.feature.regex.component.RegexGroupRenameDialog
import org.koin.androidx.compose.koinViewModel

// 全局正则组列表页：点组进组详情；+ 弹新建/导入，组卡三点 = 重命名 / 导出 / 删除
@Composable
fun RegexGroupScreen(
    viewModel: RegexGroupViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onGroupClick: (String) -> Unit = {},
) {
    RegexGroupListHost(
        viewModel = viewModel,
        onGroupClick = onGroupClick,
        onBack = onBack,
    )
}

// 组列表页无状态骨架：弹层目标态 + 挂载顺序；空态 EmptyStateHint 双轴居中
@Composable
internal fun RegexGroupScreenContent(
    uiState: RegexGroupUiState,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onGroupClick: (String) -> Unit,
    onExport: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    // true = 嵌入页签（不套 SettingsPage 骨架）
    embedded: Boolean = false,
) {
    var menuFor by remember { mutableStateOf<RegexGroup?>(null) }
    var renameFor by remember { mutableStateOf<RegexGroup?>(null) }
    var deleteFor by remember { mutableStateOf<RegexGroup?>(null) }

    if (embedded) {
        RegexGroupBody(
            uiState = uiState,
            onGroupClick = onGroupClick,
            onMore = { menuFor = it },
            // 页签形态骨架不代管滚动：本件自建滚动 + 页签条避让（工作区容器同款）
            scrollable = true,
        )
        RegexGroupMenuSheet(
            menuFor = menuFor,
            groups = uiState.groups,
            onExport = onExport,
            onRenameRequest = { renameFor = it },
            onDeleteRequest = { deleteFor = it },
            onDismiss = { menuFor = null },
        )
        RegexGroupRenameHost(renameFor = renameFor, onRename = onRename, onDismiss = { renameFor = null })
        RegexGroupDeleteDialog(deleteFor = deleteFor, onDismiss = { deleteFor = null }, onDelete = onDelete)
        return
    }

    SettingsPage(
        title = stringResource(R.string.regex_group_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.regex_group_create_title),
                )
            }
        },
        contentScrollable = !uiState.loaded || uiState.groups.isNotEmpty(),
    ) {
        RegexGroupBody(uiState = uiState, onGroupClick = onGroupClick, onMore = { menuFor = it })
    }
}

// 正则组列表体（无骨架，供独立页与「提示注入」页签共用）
@Composable
fun RegexGroupBody(
    uiState: RegexGroupUiState,
    onGroupClick: (String) -> Unit,
    onMore: (RegexGroup) -> Unit,
    // true = 页签形态：本件自建滚动 + 悬浮页签条底部避让；独立页由 SettingsPage 骨架滚
    scrollable: Boolean = false,
) {
    if (!uiState.loaded) {
        com.mine.mio.core.designsystem.component.EntityCardSkeletonList(
            scrollable = scrollable,
        )
    } else if (uiState.groups.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.regex_group_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        // 卡片间距用紧一档的 spacingS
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
            uiState.groups.forEach { group ->
                EntityCard(
                    title = group.name,
                    subtitle = stringResource(R.string.regex_group_count, group.scriptCount),
                    onClick = { onGroupClick(group.id) },
                    onMore = { onMore(group) },
                )
            }
        }
    }
}

// 三点操作弹层：重命名 / 导出 / 删除
@Composable
private fun RegexGroupMenuSheet(
    menuFor: RegexGroup?,
    groups: List<RegexGroup>,
    onExport: (String) -> Unit,
    onRenameRequest: (RegexGroup) -> Unit,
    onDeleteRequest: (RegexGroup) -> Unit,
    onDismiss: () -> Unit,
) {
    menuFor ?: return
    // 取列表实时项，避免旧快照失效
    val group = groups.firstOrNull { it.id == menuFor.id } ?: menuFor
    RegexGroupActionSheet(
        group = group,
        onRename = {
            onRenameRequest(group)
            onDismiss()
        },
        onExport = {
            onExport(group.id)
            onDismiss() // 拉起文件选择器即收起弹层
        },
        onDelete = {
            onDeleteRequest(group)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

// 重命名弹窗：确认后回传 (id, 新名) 并收窗
@Composable
private fun RegexGroupRenameHost(
    renameFor: RegexGroup?,
    onRename: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    renameFor ?: return
    RegexGroupRenameDialog(
        group = renameFor,
        onConfirm = { name ->
            onRename(renameFor.id, name)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

// 删除确认弹窗：文案带组名 + 脚本数，删组级联删脚本
@Composable
private fun RegexGroupDeleteDialog(
    deleteFor: RegexGroup?,
    onDismiss: () -> Unit,
    onDelete: (String) -> Unit,
) {
    deleteFor ?: return
    ConfirmDeleteDialog(
        title = stringResource(R.string.regex_group_delete_title),
        message = stringResource(R.string.regex_group_delete_message, deleteFor.name, deleteFor.scriptCount),
        onDismiss = onDismiss,
        onConfirm = {
            onDelete(deleteFor.id)
            onDismiss()
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun RegexGroupScreenPreview() {
    MioTheme {
        RegexGroupScreenContent(
            uiState = RegexGroupUiState(
                groups = listOf(
                    RegexGroup(id = "g1", name = "去思维链套装", scriptCount = 3),
                    RegexGroup(id = "g2", name = "新正则组", scriptCount = 0),
                )
            ),
            onBack = {},
            onCreateClick = {},
            onGroupClick = {},
            onExport = {},
            onRename = { _, _ -> },
            onDelete = {},
        )
    }
}
