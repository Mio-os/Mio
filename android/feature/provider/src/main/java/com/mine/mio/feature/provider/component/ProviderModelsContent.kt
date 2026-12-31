package com.mine.mio.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.ModelCard
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.feature.provider.R
import com.mine.mio.core.designsystem.theme.mioBaselines

// 模型列表页专属尺寸（本文件私有）
private val ModelListPageInset = 15.dp

// 模型页：单列模型行卡列表；获取/手动添加由详情页底部动作圆驱动，长按删除走确认弹窗。
@Composable
fun ProviderModelsContent(
    models: List<ModelInfo>,
    availableModels: List<ModelInfo>,
    showPicker: Boolean,
    onShowPickerChange: (Boolean) -> Unit,
    onDeleteModel: (String) -> Unit,
    onModelClick: (ModelInfo) -> Unit,
    onAddModel: (ModelInfo) -> Unit,
    availableModelsLoading: Boolean = false,
    availableModelsError: String? = null,
    onRetryFetchModels: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var deleting by remember { mutableStateOf<ModelInfo?>(null) }

    ModelList(
        models = models,
        onModelClick = onModelClick,
        onDeleteModel = { deleting = it },
        modifier = modifier,
    )

    deleting?.let { model ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.provider_model_delete_title),
            message = stringResource(R.string.provider_model_delete_message, model.name),
            onDismiss = { deleting = null },
            onConfirm = {
                onDeleteModel(model.id)
                deleting = null
            },
        )
    }
    if (showPicker) {
        ModelPickerMount(
            availableModels = availableModels,
            models = models,
            loading = availableModelsLoading,
            error = availableModelsError,
            onRetry = onRetryFetchModels,
            onAddModel = onAddModel,
            onDeleteModel = onDeleteModel,
            onDismiss = { onShowPickerChange(false) },
        )
    }
}

// 列表区：单列模型行卡；底部避让悬浮药丸。
@Composable
private fun ModelList(
    models: List<ModelInfo>,
    onModelClick: (ModelInfo) -> Unit,
    onDeleteModel: (ModelInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lazyListState = rememberLazyListState()
    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = ModelListPageInset,
                end = ModelListPageInset,
                top = LocalSettingsTabsTopInset.current + ModelListPageInset,
                bottom = MaterialTheme.mioBaselines.segmentTabClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioShapes.groupItemSpacing),
            state = lazyListState,
        ) {
            // 无模型时整页留空
            itemsIndexed(models, key = { _, it -> it.id }) { index, model ->
                ModelCard(
                    model = model,
                    onClick = { onModelClick(model) },
                    onLongClick = { onDeleteModel(model) },
                    onOpenSettings = { onModelClick(model) },
                    isFirst = index == 0,
                    isLast = index == models.lastIndex,
                )
            }
        }
    }
}

// 挑选器挂载：勾选态按 wire 名比对，取消勾选按 wire 名反查本地行卸载。
@Composable
private fun ModelPickerMount(
    availableModels: List<ModelInfo>,
    models: List<ModelInfo>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onAddModel: (ModelInfo) -> Unit,
    onDeleteModel: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModelPickerSheet(
        available = availableModels,
        // 勾选态按 wire 名比对（available 未持久化无主键）
        selectedIds = models.map { it.wireId }.toSet(),
        loading = loading,
        error = error,
        onRetry = onRetry,
        onToggle = { model, checked ->
            if (checked) {
                onAddModel(model)
            } else {
                // 取消勾选 = 卸载：按 wire 名反查本地行再删
                models.firstOrNull { it.wireId == model.wireId }?.let { onDeleteModel(it.id) }
            }
        },
        onDismiss = onDismiss,
    )
}
