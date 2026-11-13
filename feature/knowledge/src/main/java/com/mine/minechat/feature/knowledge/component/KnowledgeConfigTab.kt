package com.mine.minechat.feature.knowledge.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.HollowThumbSlider
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.knowledge.KnowledgeDetailUiState
import com.mine.minechat.feature.knowledge.KnowledgeModelSheet
import com.mine.minechat.feature.knowledge.R

// 配置 TAB 私有尺寸（单文件独用 → 文件顶部集中声明）
private val configChevronSize = 20.dp

// 配置 TAB：名称 + 模型（嵌入必选 / 排序可选可清除）+ 检索参数（topK / 阈值 / 维度）+ 隐私提示；
// 无状态纯渲染，改动全部回调上抛（ViewModel 防抖落库）
@Composable
internal fun KnowledgeConfigTab(
    uiState: KnowledgeDetailUiState,
    onNameChange: (String) -> Unit,
    onEmbeddingModelClick: () -> Unit,
    onRerankModelClick: () -> Unit,
    onRerankClear: () -> Unit,
    onTopKChange: (Float) -> Unit,
    onTopKChangeFinished: () -> Unit,
    onThresholdChange: (Float) -> Unit,
    onThresholdChangeFinished: () -> Unit,
    onDimensionsChange: (String) -> Unit,
    onModelSelect: (String) -> Unit,
    onModelSheetDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Dimens.segmentTabClearance),
    ) {
        EditorTextField(
            label = stringResource(R.string.knowledge_name_label),
            value = uiState.name,
            onValueChange = onNameChange,
            modifier = Modifier.padding(bottom = Dimens.spacingL),
        )
        ModelSection(
            uiState = uiState,
            onEmbeddingModelClick = onEmbeddingModelClick,
            onRerankModelClick = onRerankModelClick,
            onRerankClear = onRerankClear,
            onModelSelect = onModelSelect,
            onModelSheetDismiss = onModelSheetDismiss,
        )
        RetrievalSection(
            uiState = uiState,
            onTopKChange = onTopKChange,
            onTopKChangeFinished = onTopKChangeFinished,
            onThresholdChange = onThresholdChange,
            onThresholdChangeFinished = onThresholdChangeFinished,
        )
        EditorTextField(
            label = stringResource(R.string.knowledge_config_dimensions),
            value = uiState.dimensionsText,
            onValueChange = onDimensionsChange,
            keyboardType = KeyboardType.Number,
            placeholder = stringResource(R.string.knowledge_config_dimensions_placeholder),
            supportingText = stringResource(R.string.knowledge_config_dimensions_hint),
            modifier = Modifier.padding(top = Dimens.spacingL),
        )
        Text(
            text = stringResource(R.string.knowledge_config_privacy),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
            modifier = Modifier.padding(top = Dimens.spacingM),
        )
        Spacer(modifier = Modifier.height(Dimens.spacingL))
    }
}

// 模型分组：嵌入模型（必选）+ 排序模型（可选，已选时给清除叉）。
// 两行各自行内锚定平铺模型菜单（候选已按 ModelType 过滤，菜单态住 ViewModel 的 modelSheet）。
@Composable
private fun ModelSection(
    uiState: KnowledgeDetailUiState,
    onEmbeddingModelClick: () -> Unit,
    onRerankModelClick: () -> Unit,
    onRerankClear: () -> Unit,
    onModelSelect: (String) -> Unit,
    onModelSheetDismiss: () -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.knowledge_config_models)) }) {
        item(
            onClick = onEmbeddingModelClick,
            headlineContent = {
                ModelMenuHeadline(
                    titleRes = R.string.knowledge_config_embedding,
                    models = uiState.embeddingModels,
                    currentModelId = uiState.embeddingModelId,
                    expanded = uiState.modelSheet == KnowledgeModelSheet.EMBEDDING,
                    onSelect = onModelSelect,
                    onDismiss = onModelSheetDismiss,
                )
            },
            supportingContent = {
                Text(
                    uiState.embeddingModelName
                        ?: uiState.embeddingModelId.ifBlank { stringResource(R.string.knowledge_config_embedding_hint) }
                )
            },
            trailingContent = { ConfigChevron() },
        )
        item(
            onClick = onRerankModelClick,
            headlineContent = {
                ModelMenuHeadline(
                    titleRes = R.string.knowledge_config_rerank,
                    models = uiState.rerankModels,
                    currentModelId = uiState.rerankModelId,
                    expanded = uiState.modelSheet == KnowledgeModelSheet.RERANK,
                    onSelect = onModelSelect,
                    onDismiss = onModelSheetDismiss,
                )
            },
            supportingContent = {
                Text(
                    uiState.rerankModelName
                        ?: uiState.rerankModelId.ifBlank { stringResource(R.string.knowledge_config_rerank_off) }
                )
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (uiState.rerankModelId.isNotBlank()) {
                        IconButton(onClick = onRerankClear) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = stringResource(R.string.knowledge_config_rerank_clear),
                                modifier = Modifier.size(configChevronSize),
                            )
                        }
                    }
                    ConfigChevron()
                }
            },
        )
    }
}

// 模型行头：标题 + 行内锚定的平铺模型菜单（嵌入/排序均无长按解绑：清除走排序行的叉；
// 开合/拦截层/返回键归 AppPopover）。
@Composable
private fun ModelMenuHeadline(
    titleRes: Int,
    models: List<ModelInfo>,
    currentModelId: String,
    expanded: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AppPopover(expanded = expanded, onDismiss = onDismiss) {
        Text(text = stringResource(titleRes))
        ModelSelectMenu(
            models = models,
            currentModelId = currentModelId,
            onSelect = onSelect,
            onDismissRequest = onDismiss,
            expanded = expanded,
        )
    }
}

// 检索分组：Top K（1..20 整数档）与相似度阈值（0..1）两根滑杆
@Composable
private fun RetrievalSection(
    uiState: KnowledgeDetailUiState,
    onTopKChange: (Float) -> Unit,
    onTopKChangeFinished: () -> Unit,
    onThresholdChange: (Float) -> Unit,
    onThresholdChangeFinished: () -> Unit,
) {
    CardGroup(
        title = { Text(stringResource(R.string.knowledge_config_retrieval)) },
        modifier = Modifier.padding(top = Dimens.spacingL),
    ) {
        item(
            headlineContent = { SliderHeadline(stringResource(R.string.knowledge_config_topk), uiState.topK.toString()) },
            supportingContent = {
                // 有状态滑条：rememberSliderState 持拖动位，uiState 外部变化经 LaunchedEffect 同步回
                val topKState = rememberSliderState(uiState.topK.toFloat(), 18, 1f..20f)
                LaunchedEffect(uiState.topK) {
                    val target = uiState.topK.toFloat()
                    if (topKState.value != target) topKState.value = target
                }
                HollowThumbSlider(
                    state = topKState,
                    onValueChange = onTopKChange,
                    onValueChangeFinished = onTopKChangeFinished,
                )
            },
        )
        item(
            headlineContent = {
                SliderHeadline(
                    stringResource(R.string.knowledge_config_threshold),
                    String.format("%.2f", uiState.threshold),
                )
            },
            supportingContent = {
                val thresholdState = rememberSliderState(uiState.threshold, 0, 0f..1f)
                LaunchedEffect(uiState.threshold) {
                    if (thresholdState.value != uiState.threshold) thresholdState.value = uiState.threshold
                }
                HollowThumbSlider(
                    state = thresholdState,
                    onValueChange = onThresholdChange,
                    onValueChangeFinished = onThresholdChangeFinished,
                )
            },
        )
    }
}

// 滑杆条目头：左标签 + 右当前值
@Composable
private fun SliderHeadline(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label)
        Text(text = value, color = MaterialTheme.textColors.link)
    }
}

@Composable
private fun ConfigChevron() {
    Icon(
        imageVector = AppIcons.Chevron_Right,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.outline,
        modifier = Modifier.size(configChevronSize),
    )
}

@Preview(showBackground = true)
@Composable
private fun KnowledgeConfigTabPreview() {
    MineChatTheme {
        KnowledgeConfigTab(
            uiState = KnowledgeDetailUiState(
                kbId = "kb1",
                name = "世界观设定",
                tab = 1,
                embeddingModelId = "text-embedding-v4",
                rerankModelId = "",
            ),
            onEmbeddingModelClick = {},
            onRerankModelClick = {},
            onRerankClear = {},
            onNameChange = {},
            onTopKChange = {},
            onTopKChangeFinished = {},
            onThresholdChange = {},
            onThresholdChangeFinished = {},
            onDimensionsChange = {},
            onModelSelect = {},
            onModelSheetDismiss = {},
        )
    }
}
