package com.mine.minechat.feature.regex

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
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
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.feature.regex.component.RegexGroupActionSheet
import com.mine.minechat.feature.regex.component.RegexGroupListHost
import com.mine.minechat.feature.regex.component.RegexGroupRenameDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 全局正则组列表页（设置页「正则表达式」入口）：组制仅全局级成立——
 * 全局脚本是「外挂」，按组（= 一套脚本包）组织；点组进组详情（RegexScreen 复用，
 * 标题 = 组名）。右上角 + 弹「添加正则组」弹窗：名称输入 + 新建正则组 / 导入正则文件
 * （多选，全部选中文件的脚本进同一个新组）；组卡三点 = 重命名 / 导出（整组一文件，
 * D2）/ 删除（删组级联删组内脚本）。
 */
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

/**
 * 组列表页无状态骨架：主件只留三个弹层目标态 + 挂载顺序；
 * 菜单弹层 / 重命名弹窗 / 删除确认各自内聚为私有子件。
 * 空态统一批：手搭 Scaffold 迁回 SettingsPage 骨架（提示条走全局单宿主（app 根层 AppSnackbarRoot），本页不再挂槽），
 * 空态改 EmptyStateHint 双轴居中（contentScrollable 随列表空/非空切换）。
 */
@Composable
internal fun RegexGroupScreenContent(
    uiState: RegexGroupUiState,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onGroupClick: (String) -> Unit,
    onExport: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    /** true = 嵌入页签（不套 SettingsPage 骨架）。 */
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
        contentScrollable = uiState.groups.isNotEmpty(),
    ) {
        RegexGroupBody(uiState = uiState, onGroupClick = onGroupClick, onMore = { menuFor = it })
    }
}

/** 正则组列表体（无骨架，供独立页与「提示注入」页签共用）。 */
@Composable
fun RegexGroupBody(
    uiState: RegexGroupUiState,
    onGroupClick: (String) -> Unit,
    onMore: (RegexGroup) -> Unit,
) {
    if (uiState.groups.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.regex_group_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        // 卡片间距 spacingS（骨架默认档 spacingL 是分组间距，列表气泡间要紧一档）。
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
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

/** 三点操作弹层：重命名 / 导出 / 删除（导出拉起 SAF 即收起；其余转对应弹窗）。 */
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
    // 取列表实时项（重命名/计数走库回流，捕获的旧快照可能已失效）
    val group = groups.firstOrNull { it.id == menuFor.id } ?: menuFor
    RegexGroupActionSheet(
        group = group,
        onRename = {
            onRenameRequest(group)
            onDismiss()
        },
        onExport = {
            onExport(group.id)
            onDismiss() // 拉起文件选择器即收起弹层（同预设）
        },
        onDelete = {
            onDeleteRequest(group)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** 重命名弹窗（RegexGroupRenameDialog）：确认后回传 (id, 新名) 并收窗。 */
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

/** 删除确认弹窗（公共 ConfirmDeleteDialog；文案带组名 + 脚本数，删组级联删脚本）。 */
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
    MineChatTheme {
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
