package com.mine.minechat.feature.provider

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.model.Provider
import com.mine.minechat.feature.provider.component.ProviderListContent
import org.koin.androidx.compose.koinViewModel

// 提供商列表页薄壳：注入 VM + 收集 uiState；onProviderClick 带整对象（详情页首帧兜底快照）。
@Composable
fun ProviderScreen(
    viewModel: ProviderViewModel = koinViewModel(),
    frame: @Composable (actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit, body: @Composable () -> Unit) -> Unit,
    onProviderClick: (Provider) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingProvider by viewModel.pendingOpenProvider.collectAsStateWithLifecycle()
    LaunchedEffect(pendingProvider) {
        pendingProvider?.let { provider ->
            viewModel.onPendingOpenConsumed()
            onProviderClick(provider)
        }
    }
    ProviderListContent(
        uiState = uiState,
        frame = frame,
        onProviderClick = onProviderClick,
        onMove = viewModel::onMove,
        onDragFinished = viewModel::onDragFinished,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
        onDismissDelete = viewModel::onDismissDelete,
        onAddClick = viewModel::onAddClick,
        onTemplatePick = viewModel::onTemplatePick,
        onDismissTemplate = viewModel::onDismissTemplate,
    )
}
