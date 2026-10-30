package com.mine.minechat.feature.preset.component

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.feature.preset.PresetListItem
import com.mine.minechat.feature.preset.PresetUiState
import com.mine.minechat.feature.preset.R

/**
 * 预设列表页无状态骨架：公共 SettingsPage（右上 + 新建；提示条走全局单宿主（app 根层 AppSnackbarRoot），本页不再挂槽）
 * + 卡片列表 + 三点操作弹层 + 删除确认；
 * 自 Screen 拆出守 200 行软上限。
 *
 * ④ A批拆包：主件只留顶栏态 + 弹层目标态 + 挂载顺序；顶栏 / 列表列（scrollBehavior 随迁）/
 * 三点弹层（实时项解析随迁）/ 删除确认各自内聚为私有子件。
 * 空态统一批：手搭 Scaffold 迁回 SettingsPage 骨架（提示条走全局单宿主（app 根层 AppSnackbarRoot），本页不再挂槽），
 * 空态改 EmptyStateHint 双轴居中（contentScrollable 随列表空/非空切换——滚动容器内无法垂直居中）。
 */
@Composable
internal fun PresetListContent(
    uiState: PresetUiState,
    onBack: () -> Unit,
    onPresetClick: (String) -> Unit,
    onCreateClick: () -> Unit,
    onCopy: (String) -> Unit,
    onExport: (String) -> Unit,
    onDelete: (String) -> Unit,
    /** true = 嵌入页签（不套 SettingsPage 骨架）。 */
    embedded: Boolean = false,
) {
    var menuFor by remember { mutableStateOf<PresetListItem?>(null) }
    var deleteFor by remember { mutableStateOf<PresetListItem?>(null) }

    if (embedded) {
        PresetBody(
            uiState = uiState,
            onPresetClick = onPresetClick,
            onMore = { menuFor = it },
        )
        PresetMenuSheet(
            menuFor = menuFor,
            presets = uiState.presets,
            onCopy = onCopy,
            onExport = onExport,
            onDeleteRequest = { deleteFor = it },
            onDismiss = { menuFor = null },
        )
        PresetDeleteDialog(deleteFor = deleteFor, onDismiss = { deleteFor = null }, onDelete = onDelete)
        return
    }

    SettingsPage(
        title = stringResource(R.string.preset_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.preset_create),
                )
            }
        },
        contentScrollable = uiState.presets.isNotEmpty(),
    ) {
        PresetBody(uiState = uiState, onPresetClick = onPresetClick, onMore = { menuFor = it })
    }

    PresetMenuSheet(
        menuFor = menuFor,
        presets = uiState.presets,
        onCopy = onCopy,
        onExport = onExport,
        onDeleteRequest = { deleteFor = it },
        onDismiss = { menuFor = null },
    )
    PresetDeleteDialog(
        deleteFor = deleteFor,
        onDismiss = { deleteFor = null },
        onDelete = onDelete,
    )
}

/** 三点操作弹层：复制 / 导出 / 删除（转确认弹窗）。 */
@Composable
private fun PresetMenuSheet(
    menuFor: PresetListItem?,
    presets: List<PresetListItem>,
    onCopy: (String) -> Unit,
    onExport: (String) -> Unit,
    onDeleteRequest: (PresetListItem) -> Unit,
    onDismiss: () -> Unit,
) {
    menuFor ?: return
    // 取列表实时项（复制/删除后列表回流，捕获的旧快照可能已失效）
    val preset = presets.firstOrNull { it.id == menuFor.id } ?: menuFor
    PresetActionSheet(
        preset = preset,
        onCopy = {
            onCopy(preset.id)
            onDismiss()
        },
        onExport = {
            onExport(preset.id)
            onDismiss() // 拉起文件选择器即收起弹层（对齐 MR：回调后弹层已关）
        },
        onDelete = {
            onDeleteRequest(preset)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** 删除确认弹窗（公共 ConfirmDeleteDialog）。 */
@Composable
private fun PresetDeleteDialog(
    deleteFor: PresetListItem?,
    onDismiss: () -> Unit,
    onDelete: (String) -> Unit,
) {
    deleteFor ?: return
    ConfirmDeleteDialog(
        title = stringResource(R.string.preset_delete_title),
        message = stringResource(R.string.preset_delete_message, deleteFor.name),
        onDismiss = onDismiss,
        onConfirm = {
            onDelete(deleteFor.id)
            onDismiss()
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun PresetListContentPreview() {
    MineChatTheme {
        PresetListContent(
            uiState = PresetUiState(
                presets = listOf(
                    PresetListItem("p1", "默认预设"),
                    PresetListItem("p2", "角色扮演增强"),
                ),
            ),
            onBack = {},
            onPresetClick = {},
            onCreateClick = {},
            onCopy = {},
            onExport = {},
            onDelete = {},
        )
    }
}

/** 预设列表体（无骨架，供独立页与「提示注入」页签共用）。 */
@Composable
fun PresetBody(
    uiState: PresetUiState,
    onPresetClick: (String) -> Unit,
    onMore: (PresetListItem) -> Unit,
) {
    if (uiState.presets.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.preset_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        // 卡片间距 spacingS（骨架默认档 spacingL 是分组间距，列表气泡间要紧一档）。
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            uiState.presets.forEach { preset ->
                val displayName = preset.name.ifBlank { stringResource(R.string.preset_untitled) }
                EntityCard(
                    title = displayName,
                    // 内置默认预设（B5）：徽标 + 无删除入口（要改 = 复制一份；仓储层另有防线）
                    badge = if (preset.id == BUILTIN_PRESET_ID) stringResource(R.string.preset_builtin_badge) else null,
                    onClick = { onPresetClick(preset.id) },
                    onMore = { onMore(preset) },
                )
            }
        }
    }
}
