package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.BrandIconType
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ChatChannelPreset
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.ProviderUiState
import com.mine.minechat.feature.provider.R
import kotlinx.coroutines.flow.distinctUntilChanged
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

// 拖拽中的卡片缩放比
private val DraggingScale = 0.95f

// 提供商列表页无状态骨架：SettingsPage + 可拖拽 EntityCard 列表 + 三点弹层 + 双弹窗挂载。
// contentScrollable = false：列表自持拖拽 LazyColumn，骨架关纵滚让高度有界。
@Composable
internal fun ProviderListContent(
    uiState: ProviderUiState,
    onBack: () -> Unit,
    onProviderClick: (Provider) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDragFinished: () -> Unit,
    onDeleteRequest: (String) -> Unit,
    onDeleteConfirm: () -> Unit,
    onDismissDelete: () -> Unit,
    onAddClick: () -> Unit,
    onFormatPick: (ProviderType) -> Unit,
    onPresetPick: (ChatChannelPreset) -> Unit,
    onDismissFormat: () -> Unit,
    onDismissCreate: () -> Unit,
    onCreateNameChange: (String) -> Unit,
    onCreateConfirm: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<Provider?>(null) }

    SettingsPage(
        title = stringResource(R.string.provider_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onAddClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.provider_add),
                )
            }
        },
        contentScrollable = false,
    ) {
        ProviderReorderableList(
            providers = uiState.providers,
            onMove = onMove,
            onDragFinished = onDragFinished,
            onProviderClick = onProviderClick,
            onMoreClick = { menuFor = it },
        )
    }

    ProviderMenuSheet(
        menuFor = menuFor,
        providers = uiState.providers,
        onDeleteRequest = onDeleteRequest,
        onDismiss = { menuFor = null },
    )
    ProviderListDialogs(
        uiState = uiState,
        onDeleteConfirm = onDeleteConfirm,
        onDismissDelete = onDismissDelete,
        onDismissCreate = onDismissCreate,
        onFormatPick = onFormatPick,
        onPresetPick = onPresetPick,
        onDismissFormat = onDismissFormat,
        onCreateNameChange = onCreateNameChange,
        onCreateConfirm = onCreateConfirm,
    )
}

// 可拖拽排序列表：整卡长按拖拽，结束一次性写回 Room。
@Composable
private fun ProviderReorderableList(
    providers: List<Provider>,
    onMove: (Int, Int) -> Unit,
    onDragFinished: () -> Unit,
    onProviderClick: (Provider) -> Unit,
    onMoreClick: (Provider) -> Unit,
) {
    val listState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        onMove(from.index, to.index)
    }

    LaunchedEffect(reorderableState) {
        snapshotFlow { reorderableState.isAnyItemDragging }
            .distinctUntilChanged()
            .collect { dragging ->
                if (!dragging) onDragFinished()
            }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        items(providers, key = { it.id }) { provider ->
            ReorderableItem(state = reorderableState, key = provider.id) { isDragging ->
                EntityCard(
                    title = provider.name,
                    subtitle = providerSubtitle(provider),
                    onClick = { onProviderClick(provider) },
                    onMore = { onMoreClick(provider) },
                    // 行首图标走 EntityCard 内置品牌分发器
                    iconType = BrandIconType.Provider,
                    modifier = Modifier
                        .longPressDraggableHandle()
                        .graphicsLayer {
                            scaleX = if (isDragging) DraggingScale else 1f
                            scaleY = if (isDragging) DraggingScale else 1f
                        },
                )
            }
        }
    }
}

// 三点动作弹层：取列表实时项，避免旧快照失效。
@Composable
private fun ProviderMenuSheet(
    menuFor: Provider?,
    providers: List<Provider>,
    onDeleteRequest: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    menuFor ?: return
    val provider = providers.firstOrNull { it.id == menuFor.id } ?: menuFor
    ProviderActionSheet(
        provider = provider,
        onDelete = {
            onDeleteRequest(provider.id)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

// 新建两步（格式弹层 → 名称弹窗）+ 删除确认弹窗挂载。
@Composable
private fun ProviderListDialogs(
    uiState: ProviderUiState,
    onDeleteConfirm: () -> Unit,
    onDismissDelete: () -> Unit,
    onDismissCreate: () -> Unit,
    onFormatPick: (ProviderType) -> Unit,
    onPresetPick: (ChatChannelPreset) -> Unit,
    onDismissFormat: () -> Unit,
    onCreateNameChange: (String) -> Unit,
    onCreateConfirm: () -> Unit,
) {
    if (uiState.showFormatSheet) {
        ProviderFormatSheet(
            selected = uiState.createType,
            onSelect = onFormatPick,
            onPreset = onPresetPick,
            onDismiss = onDismissFormat,
        )
    }

    if (uiState.showCreateDialog) {
        ProviderCreateDialog(
            type = uiState.createType,
            name = uiState.createName,
            canSubmit = uiState.canCreate,
            onNameChange = onCreateNameChange,
            onDismiss = onDismissCreate,
            onConfirm = onCreateConfirm,
        )
    }

    if (uiState.showDeleteDialog) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.provider_delete_title),
            message = stringResource(R.string.provider_delete_message, uiState.deleteTargetName),
            onDismiss = onDismissDelete,
            onConfirm = onDeleteConfirm,
        )
    }
}

// 行副标题：格式名 + 禁用态。
@Composable
private fun providerSubtitle(provider: Provider): String = buildList {
    add(providerTypeName(provider.type))
    if (!provider.enabled) add(stringResource(R.string.provider_state_disabled))
}.joinToString(" · ")

@Preview(showBackground = true)
@Composable
private fun ProviderListContentPreview() {
    MineChatTheme {
        ProviderListContent(
            uiState = ProviderUiState(
                providers = listOf(
                    Provider("1", "OpenAI", ProviderType.OpenAI),
                    Provider("2", "Claude", ProviderType.Claude),
                    Provider("3", "Gemini", ProviderType.Google, enabled = false),
                    Provider("4", "DeepSeek", ProviderType.OpenAI),
                ),
            ),
            onBack = {},
            onProviderClick = {},
            onMove = { _, _ -> },
            onDragFinished = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
            onDismissDelete = {},
            onAddClick = {},
            onDismissCreate = {},
            onFormatPick = {},
            onPresetPick = {},
            onDismissFormat = {},
            onCreateNameChange = {},
            onCreateConfirm = {},
        )
    }
}
