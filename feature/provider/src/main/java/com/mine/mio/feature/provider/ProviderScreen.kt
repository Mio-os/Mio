package com.mine.mio.feature.provider

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.model.Provider
import com.mine.mio.feature.provider.component.ProviderListContent
import org.koin.androidx.compose.koinViewModel

// 提供商列表页薄壳：注入 VM + 收集 uiState；onProviderClick 带整对象（详情页首帧兜底快照）。
@Composable
fun ProviderScreen(
    viewModel: ProviderViewModel = koinViewModel(),
    onProviderClick: (Provider) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingProvider by viewModel.pendingOpenProvider.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(viewModel, snackbar) { viewModel.events.collect { snackbar.show(it) } }
    LaunchedEffect(pendingProvider) {
        pendingProvider?.let { provider ->
            viewModel.onPendingOpenConsumed()
            onProviderClick(provider)
        }
    }
    ProviderListContent(
        uiState = uiState,
        onProviderClick = onProviderClick,
        onMove = viewModel::onMove,
        onDragFinished = viewModel::onDragFinished,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
        onDismissDelete = viewModel::onDismissDelete,
        onTemplatePick = viewModel::onTemplatePick,
        onDismissTemplate = viewModel::onDismissTemplate,
    )
}
