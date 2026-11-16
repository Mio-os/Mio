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
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.HollowThumbSlider
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.feature.knowledge.KnowledgeDetailUiState
import com.mine.minechat.feature.knowledge.KnowledgeModelSheet
import com.mine.minechat.feature.knowledge.R

private val clearModelIconSize = 20.dp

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
        Spacer(modifier = Modifier.height(Dimens.spacingL))
    }
}

@Composable
private fun ModelSection(
    uiState: KnowledgeDetailUiState,
    onEmbeddingModelClick: () -> Unit,
    onRerankModelClick: () -> Unit,
    onRerankClear: () -> Unit,
    onModelSelect: (String) -> Unit,
    onModelSheetDismiss: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        CardGroup(title = { Text(stringResource(R.string.knowledge_config_models)) }) {
            modelItem(
                titleRes = R.string.knowledge_config_embedding,
                subtitleRes = R.string.knowledge_config_embedding_hint,
                models = uiState.embeddingModels,
                currentModelId = uiState.embeddingModelId,
                expanded = uiState.modelSheet == KnowledgeModelSheet.EMBEDDING,
                onClick = onEmbeddingModelClick,
                onSelect = onModelSelect,
                onDismiss = onModelSheetDismiss,
            )
        }
        CardGroup {
            modelItem(
                titleRes = R.string.knowledge_config_rerank,
                subtitleRes = R.string.knowledge_config_rerank_hint,
                models = uiState.rerankModels,
                currentModelId = uiState.rerankModelId,
                expanded = uiState.modelSheet == KnowledgeModelSheet.RERANK,
                onClick = onRerankModelClick,
                onSelect = onModelSelect,
                onDismiss = onModelSheetDismiss,
                trailingContent = if (uiState.rerankModelId.isNotBlank()) {
                    { ClearRerankButton(onClick = onRerankClear) }
                } else {
                    null
                },
            )
        }
    }
}

private fun CardGroupScope.modelItem(
    titleRes: Int,
    subtitleRes: Int,
    models: List<ModelInfo>,
    currentModelId: String,
    expanded: Boolean,
    onClick: () -> Unit,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val selected = models.firstOrNull { it.id == currentModelId }
    item(
        onClick = onClick,
        trailingContent = trailingContent,
        headlineContent = {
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
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Text(
                    text = stringResource(subtitleRes),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.secondary,
                )
                ModelCapsule(
                    modelName = selected?.displayName,
                    noneText = stringResource(R.string.knowledge_config_none_selected),
                    brandName = selected?.wireId,
                )
            }
        },
    )
}

@Composable
private fun ClearRerankButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            imageVector = AppIcons.Close,
            contentDescription = stringResource(R.string.knowledge_config_rerank_clear),
            modifier = Modifier.size(clearModelIconSize),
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

@Preview(showBackground = true)
@Composable
private fun KnowledgeConfigTabPreview() {
    MineChatTheme {
        KnowledgeConfigTab(
            uiState = KnowledgeDetailUiState(
                kbId = "kb1",
                name = "世界观设定",
                tab = 1,
                embeddingModelId = "embedding",
                allModels = listOf(
                    ModelInfo(
                        id = "embedding",
                        wireId = "text-embedding-3-small",
                        name = "Text Embedding 3 Small",
                        providerId = "openai",
                        type = ModelType.EMBEDDING,
                    ),
                ),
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
