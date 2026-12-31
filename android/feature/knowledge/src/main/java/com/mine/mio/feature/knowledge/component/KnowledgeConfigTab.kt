package com.mine.mio.feature.knowledge.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.rememberModelBinding
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.feature.knowledge.KnowledgeDetailUiState
import com.mine.mio.feature.knowledge.R
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.component.MioSlider
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
internal fun KnowledgeConfigTab(
    uiState: KnowledgeDetailUiState,
    onNameChange: (String) -> Unit,
    onEmbeddingModelSelect: (String) -> Unit,
    onRerankModelSelect: (String) -> Unit,
    onTopKChange: (Float) -> Unit,
    onTopKChangeFinished: () -> Unit,
    onThresholdChange: (Float) -> Unit,
    onThresholdChangeFinished: () -> Unit,
    onDimensionsChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = LocalSettingsTabsTopInset.current, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
    ) {
        EditorTextField(
            label = stringResource(R.string.knowledge_name_label),
            value = uiState.name,
            onValueChange = onNameChange,
            modifier = Modifier.padding(bottom = MaterialTheme.mioSpacing.l),
        )
        ModelSection(
            uiState = uiState,
            onEmbeddingModelSelect = onEmbeddingModelSelect,
            onRerankModelSelect = onRerankModelSelect,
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
            modifier = Modifier.padding(top = MaterialTheme.mioSpacing.l),
        )
        Spacer(modifier = Modifier.height(MaterialTheme.mioSpacing.l))
    }
}

@Composable
private fun ModelSection(
    uiState: KnowledgeDetailUiState,
    onEmbeddingModelSelect: (String) -> Unit,
    onRerankModelSelect: (String) -> Unit,
) {
    val noneSelected = stringResource(R.string.knowledge_config_none_selected)
    val embedding = rememberModelBinding(
        title = stringResource(R.string.knowledge_config_embedding),
        selectedId = uiState.embeddingModelId,
        models = uiState.embeddingModels,
        onSelect = onEmbeddingModelSelect,
        description = stringResource(R.string.knowledge_config_embedding_hint),
        noneText = noneSelected,
    )
    val rerank = rememberModelBinding(
        title = stringResource(R.string.knowledge_config_rerank),
        selectedId = uiState.rerankModelId,
        models = uiState.rerankModels,
        onSelect = onRerankModelSelect,
        description = stringResource(R.string.knowledge_config_rerank_hint),
        noneText = noneSelected,
    )
    CardGroup(title = { Text(stringResource(R.string.knowledge_config_models)) }) {
        embedding()
        rerank()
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
        modifier = Modifier.padding(top = MaterialTheme.mioSpacing.l),
    ) {
        item(
            headlineContent = { SliderHeadline(stringResource(R.string.knowledge_config_topk), uiState.topK.toString()) },
            supportingContent = {
                MioSlider(
                    value = uiState.topK.toFloat(),
                    onValueChange = onTopKChange,
                    onValueChangeFinished = onTopKChangeFinished,
                    valueRange = 1f..20f,
                    steps = 18,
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
                MioSlider(
                    value = uiState.threshold,
                    onValueChange = onThresholdChange,
                    onValueChangeFinished = onThresholdChangeFinished,
                    valueRange = 0f..1f,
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
    MioTheme {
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
            onEmbeddingModelSelect = {},
            onRerankModelSelect = {},
            onNameChange = {},
            onTopKChange = {},
            onTopKChangeFinished = {},
            onThresholdChange = {},
            onThresholdChangeFinished = {},
            onDimensionsChange = {},
        )
    }
}
