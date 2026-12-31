package com.mine.mio.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntityCardSkeletonList
import com.mine.mio.core.designsystem.component.LoadableListContent
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.feature.provider.ProviderTemplate
import com.mine.mio.feature.provider.ProviderUiState
import com.mine.mio.feature.provider.R
import kotlinx.coroutines.flow.drop
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 拖拽中的卡片缩放比
private val DraggingScale = 0.95f

@Composable
internal fun ProviderListContent(
    uiState: ProviderUiState,
    onProviderClick: (Provider) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDragFinished: () -> Unit,
    onDeleteRequest: (String) -> Unit,
    onDeleteConfirm: () -> Unit,
    onDismissDelete: () -> Unit,
    onTemplatePick: (ProviderTemplate) -> Unit,
    onDismissTemplate: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<Provider?>(null) }

    LoadableListContent(
        loaded = uiState.loaded,
        isEmpty = uiState.providers.isEmpty(),
        emptyText = stringResource(R.string.provider_empty),
        skeleton = {
            EntityCardSkeletonList(
                scrollable = true,
                contentPadding = PaddingValues(horizontal = MaterialTheme.mioBaselines.pageSideInset),
            )
        },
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
        onTemplatePick = onTemplatePick,
        onDismissTemplate = onDismissTemplate,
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
            .drop(1)
            .collect { dragging ->
                if (!dragging) onDragFinished()
            }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = MaterialTheme.mioBaselines.pageSideInset, end = MaterialTheme.mioBaselines.pageSideInset,
            top = LocalSettingsTabsTopInset.current + MaterialTheme.mioSpacing.l, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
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
    onTemplatePick: (ProviderTemplate) -> Unit,
    onDismissTemplate: () -> Unit,
) {
    if (uiState.showTemplateSheet) {
        ProviderTemplateSheet(
            onSelect = onTemplatePick,
            onDismiss = onDismissTemplate,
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
    MioTheme {
        ProviderListContent(
            uiState = ProviderUiState(
                providers = listOf(
                    Provider("1", "OpenAI", ProviderType.OpenAI),
                    Provider("2", "Claude", ProviderType.Claude),
                    Provider("3", "Gemini", ProviderType.Google, enabled = false),
                    Provider("4", "DeepSeek", ProviderType.OpenAI),
                ),
            ),
            onProviderClick = {},
            onMove = { _, _ -> },
            onDragFinished = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
            onDismissDelete = {},
            onTemplatePick = {},
            onDismissTemplate = {},
        )
    }
}
