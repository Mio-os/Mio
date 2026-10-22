package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.ModelCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.provider.R

// 模型列表页专属尺寸（仅本文件使用，私有集中；用户指定：页边距 15、行卡间距 8，区别于全局 pageSideInset=16）
private val ModelListPageInset = 15.dp
private val ModelListSpacing = 8.dp

/**
 * 模型页（2026-10-22 底栏改版后）：模型行卡单列列表；底部「自动获取模型」悬浮工具泡已撤，
 * 获取/手动添加改由详情页底部动作圆驱动（[showPicker] / [showAdd] 由宿主持有）。
 * 新增/编辑用表单弹层，自动获取用挑选器弹层；长按删除仍走确认弹窗（[deleting] 态住本件）。
 */
@Composable
fun ProviderModelsContent(
    models: List<ModelInfo>,
    availableModels: List<ModelInfo>,
    showAdd: Boolean,
    onShowAddChange: (Boolean) -> Unit,
    showPicker: Boolean,
    onShowPickerChange: (Boolean) -> Unit,
    onDeleteModel: (String) -> Unit,
    onEditModel: (ModelInfo) -> Unit,
    onAddModel: (ModelInfo) -> Unit,
    availableModelsLoading: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf<ModelInfo?>(null) }
    var deleting by remember { mutableStateOf<ModelInfo?>(null) }

    ModelList(
        models = models,
        onModelClick = { editing = it },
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
    if (showAdd) {
        ModelFormSheet(
            title = stringResource(R.string.provider_add_new_model),
            initial = emptyModel(),
            isEdit = false,
            onConfirm = { onAddModel(it); onShowAddChange(false) },
            onDismiss = { onShowAddChange(false) },
        )
    }
    editing?.let { model ->
        ModelFormSheet(
            title = stringResource(R.string.provider_edit_model),
            initial = model,
            isEdit = true,
            onConfirm = { onEditModel(it); editing = null },
            onDismiss = { editing = null },
        )
    }
    if (showPicker) {
        ModelPickerMount(
            availableModels = availableModels,
            models = models,
            loading = availableModelsLoading,
            onAddModel = onAddModel,
            onDeleteModel = onDeleteModel,
            onDismiss = { onShowPickerChange(false) },
        )
    }
}

/**
 * 列表区：单列模型行卡列表（每行卡尾部「设置」与整卡点击同路，进入编辑表单）。
 * 长按回调交出整枚 [ModelInfo]（确认弹窗要拿名字做文案，id 只够删）；
 * 底部避让取 `Dimens.segmentTabClearance`——悬浮药丸从内容上穿过，最后一条静止时露在药丸上方。
 */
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
                top = ModelListPageInset,
                bottom = Dimens.segmentTabClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(ModelListSpacing),
            state = lazyListState,
        ) {
            // 无模型时整页留空，不渲染占位文案
            items(models, key = { it.id }) { model ->
                ModelCard(
                    model = model,
                    onClick = { onModelClick(model) },
                    onLongClick = { onDeleteModel(model) },
                    onOpenSettings = { onModelClick(model) },
                )
            }
        }
    }
}

/** 挑选器挂载：勾选态按 wire 名比对，取消勾选 = 按 wire 名反查本地行卸载。 */
@Composable
private fun ModelPickerMount(
    availableModels: List<ModelInfo>,
    models: List<ModelInfo>,
    loading: Boolean,
    onAddModel: (ModelInfo) -> Unit,
    onDeleteModel: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModelPickerSheet(
        available = availableModels,
        // 挑选器勾选态按 wire 名比对（available 是未持久化形态 id=""，本地已挂载行的 id 是主键）
        selectedIds = models.map { it.wireId }.toSet(),
        loading = loading,
        onToggle = { model, checked ->
            if (checked) {
                onAddModel(model)
            } else {
                // 取消勾选 = 卸载：available 无主键，按 wire 名反查本地行再删
                models.firstOrNull { it.wireId == model.wireId }?.let { onDeleteModel(it.id) }
            }
        },
        onDismiss = onDismiss,
    )
}

private fun emptyModel() = ModelInfo(id = "", wireId = "", name = "", providerId = "")
