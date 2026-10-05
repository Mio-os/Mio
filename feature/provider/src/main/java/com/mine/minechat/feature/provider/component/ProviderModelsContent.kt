package com.mine.minechat.feature.provider.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.FloatingToolbarDefaults.ScreenOffset
import androidx.compose.material3.FloatingToolbarDefaults.floatingToolbarVerticalNestedScroll
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.feature.provider.R
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.ModelCard
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens

// 模型列表页专属尺寸（仅本文件使用，私有集中；用户指定：页边距 15、行卡间距 8，区别于全局 pageSideInset=16）
private val ModelListPageInset = 15.dp
private val ModelListSpacing = 8.dp
// 列表底部留白：避开常驻「自动获取模型」悬浮工具栏
private val ModelListBottomClearance = 128.dp

/**
 * 模型页：模型行卡单列列表（每行卡尾部一枚「设置」按钮开该模型编辑表单）+ 底部「自动获取模型」工具泡；
 * 新增/编辑用表单弹层，自动获取用挑选器弹层。
 *
 * 2026-09-26 ④ A批拆包：本函数只留弹层开关态 + 挂载顺序；列表+悬浮工具栏整块下沉
 * [ModelListSection]（expanded 仅其内部消费，随之迁入），挑选器挂载拆出 [ModelPickerMount]。
 *
 * 2026-09-29：长按删除加确认弹窗（[deleting] 态住本件）。挑选器的**取消勾选**卸载不走确认——
 * 那是一次带视觉反馈的显式开关动作，不是长按，误触概率与「长按即删」不同量级。
 */
@Composable
fun ProviderModelsContent(
    models: List<ModelInfo>,
    availableModels: List<ModelInfo>,
    onDeleteModel: (String) -> Unit,
    onEditModel: (ModelInfo) -> Unit,
    onAddModel: (ModelInfo) -> Unit,
    availableModelsLoading: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ModelInfo?>(null) }
    var deleting by remember { mutableStateOf<ModelInfo?>(null) }

    ModelListSection(
        models = models,
        availableCount = availableModels.size,
        onModelClick = { editing = it },
        onDeleteModel = { deleting = it },
        onShowPicker = { showPicker = true },
        onShowAdd = { showAdd = true },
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
            onConfirm = { onAddModel(it); showAdd = false },
            onDismiss = { showAdd = false },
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
            onDismiss = { showPicker = false },
        )
    }
}

/**
 * 列表区（2026-09-26 ④ A批拆包自 ProviderModelsContent）：单列模型行卡列表 +
 * 常驻底部「自动获取模型」大气泡（左工具箱·角标=远端获取数，右「＋」新增）。
 * expanded（工具栏展开态）与滚动联动机器全在本件内部，外界不感知。
 * 长按回调交出整枚 [ModelInfo]（确认弹窗要拿名字做文案，id 只够删）；
 * 行卡尾部「设置」按钮与整卡点击同路（[onModelClick] → 编辑表单），只是显式可见的入口。
 */
@Composable
private fun ModelListSection(
    models: List<ModelInfo>,
    availableCount: Int,
    onModelClick: (ModelInfo) -> Unit,
    onDeleteModel: (ModelInfo) -> Unit,
    onShowPicker: () -> Unit,
    onShowAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(true) }
    val lazyListState = rememberLazyListState()

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .floatingToolbarVerticalNestedScroll(
                    expanded = expanded,
                    onExpand = { expanded = true },
                    onCollapse = { expanded = false },
                ),
            contentPadding = PaddingValues(
                start = ModelListPageInset,
                end = ModelListPageInset,
                top = ModelListPageInset,
                bottom = ModelListBottomClearance,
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
        // 常驻底部的「自动获取模型」大气泡（左工具箱·角标=远端获取数，右「＋」新增）
        HorizontalFloatingToolbar(
            expanded = expanded,
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
                toolbarContainerColor = MaterialTheme.colorScheme.surfaceBright,
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = -ScreenOffset),
        ) {
            ModelToolbox(count = availableCount, onClick = onShowPicker)
            Spacer(modifier = Modifier.width(Dimens.spacingL))
            AddNewModelButton(expanded = expanded, onClick = onShowAdd)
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

/** 工具箱：右上角角标显示远端获取到的可用模型数量（对齐 MR：角标 = 获取数，非已选/已挂载数）。 */
@Composable
private fun ModelToolbox(
    count: Int,
    onClick: () -> Unit,
) {
    BadgedBox(
        badge = {
            if (count > 0) {
                Badge { Text(count.toString()) }
            }
        },
    ) {
        IconButton(onClick = onClick) {
            Icon(AppIcons.Settings_Model, contentDescription = null)
        }
    }
}

/** 「＋」按钮：展开时显示文字，收起时只剩图标（受 [expanded] 控制）。 */
@Composable
private fun AddNewModelButton(
    expanded: Boolean,
    onClick: () -> Unit,
) {
    Button(onClick = onClick) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Icon(AppIcons.Add, contentDescription = stringResource(R.string.provider_add_model))
            AnimatedVisibility(visible = expanded) {
                Text(
                    text = stringResource(R.string.provider_add_new_model),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}
