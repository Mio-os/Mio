package com.mine.mio.feature.preset.component

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.BUILTIN_PRESET_IDS
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.feature.preset.PresetListItem
import com.mine.mio.feature.preset.PresetUiState
import com.mine.mio.feature.preset.R

// 预设列表无状态骨架：SettingsPage + 卡片列表 + 三点弹层 + 删除确认
@Composable
internal fun PresetListContent(
    uiState: PresetUiState,
    onBack: () -> Unit,
    onPresetClick: (TavernPreset) -> Unit,
    onCreateClick: () -> Unit,
    onCopy: (String) -> Unit,
    onExport: (String) -> Unit,
    onDelete: (String) -> Unit,
    // true = 嵌入页签（不套 SettingsPage 骨架）
    embedded: Boolean = false,
) {
    var menuFor by remember { mutableStateOf<PresetListItem?>(null) }
    var deleteFor by remember { mutableStateOf<PresetListItem?>(null) }

    if (embedded) {
        PresetBody(
            uiState = uiState,
            onPresetClick = onPresetClick,
            onMore = { menuFor = it },
            // 页签形态骨架不代管滚动：本件自建滚动 + 页签条避让（工作区容器同款）
            scrollable = true,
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
        contentScrollable = !uiState.loaded || uiState.presets.isNotEmpty(),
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

// 三点操作弹层：复制 / 导出 / 删除（转确认弹窗）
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
    // 取列表实时项（旧快照可能已失效）
    val preset = presets.firstOrNull { it.id == menuFor.id } ?: menuFor
    PresetActionSheet(
        preset = preset,
        onCopy = {
            onCopy(preset.id)
            onDismiss()
        },
        onExport = {
            onExport(preset.id)
            onDismiss() // 拉起文件选择器即收起弹层
        },
        onDelete = {
            onDeleteRequest(preset)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

// 删除确认弹窗（公共 ConfirmDeleteDialog）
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
    MioTheme {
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

// 预设列表体（无骨架，供独立页与「提示注入」页签共用）
@Composable
fun PresetBody(
    uiState: PresetUiState,
    onPresetClick: (TavernPreset) -> Unit,
    onMore: (PresetListItem) -> Unit,
    // true = 页签形态：本件自建滚动 + 悬浮页签条底部避让；独立页由 SettingsPage 骨架滚
    scrollable: Boolean = false,
) {
    if (!uiState.loaded) {
        com.mine.mio.core.designsystem.component.EntityCardSkeletonList(
            showSubtitle = false,
            scrollable = scrollable,
        )
    } else if (uiState.presets.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.preset_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        // 卡片间距 spacingS（比骨架默认档紧一档）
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
            uiState.presets.forEach { preset ->
                val displayName = preset.name.ifBlank { stringResource(R.string.preset_untitled) }
                EntityCard(
                    title = displayName,
                    // 内置预设：徽标 + 无删除入口
                    badge = if (preset.id in BUILTIN_PRESET_IDS) stringResource(R.string.preset_builtin_badge) else null,
                    // 行点击携整预设（fullPresets 现查现取）：详情页首帧兜底快照
                    onClick = { uiState.fullPresets.firstOrNull { it.id == preset.id }?.let(onPresetClick) },
                    onMore = { onMore(preset) },
                )
            }
        }
    }
}
