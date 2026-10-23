package com.mine.minechat.feature.knowledge

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ModelSelectSheet
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.knowledge.component.KnowledgeConfigTab
import com.mine.minechat.feature.knowledge.component.KnowledgeFilesTab
import com.mine.minechat.feature.knowledge.component.importMimeTypes
import com.mine.minechat.feature.knowledge.component.readImportFile
import org.koin.androidx.compose.koinViewModel

/**
 * 知识库详情页（薄壳）：「文件 / 配置」两页签；**「添加文件」= 顶栏右上「+」**
 * （topBarActions 仅文件页签显示，预设详情批二同款——2026-10-07 用户拍板；此前底部通栏钮、
 * 区块头右侧钮两形态均即日退役）。
 * **名称 = 配置页签第一位（非顶部共享）+ 顶栏标题 = 实体名**（同日用户拍板「页面非共享 +
 * 对等页面标识」，预设批二 / 世界书详情先例补齐；改名时标题实时跟随，300ms 防抖落库在 VM）。
 * SAF 多选导入（txt/md），逐文件读字节转交 ViewModel（解析/切块/embedding 在 core:knowledge）。
 */
@Composable
fun KnowledgeDetailScreen(
    kbId: String,
    onBack: () -> Unit = {},
    viewModel: KnowledgeDetailViewModel = koinViewModel(),
) {
    LaunchedEffect(kbId) { viewModel.load(kbId) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        uris.forEach { uri ->
            context.readImportFile(uri)?.let { file ->
                viewModel.onImportFile(file.name, file.mime, file.bytes)
            }
        }
    }
    KnowledgeDetailContent(
        uiState = uiState,
        onBack = onBack,
        onAddFileClick = { importLauncher.launch(importMimeTypes) },
        onTabSelect = viewModel::onTabSelect,
        onNameChange = viewModel::onNameChange,
        onEmbeddingModelClick = viewModel::onEmbeddingModelClick,
        onRerankModelClick = viewModel::onRerankModelClick,
        onRerankClear = viewModel::onRerankClear,
        onModelSelect = viewModel::onModelSelect,
        onModelSheetDismiss = viewModel::onModelSheetDismiss,
        onTopKChange = viewModel::onTopKChange,
        onTopKChangeFinished = viewModel::onTopKChangeFinished,
        onThresholdChange = viewModel::onThresholdChange,
        onThresholdChangeFinished = viewModel::onThresholdChangeFinished,
        onDimensionsChange = viewModel::onDimensionsChange,
        onRetryDocument = viewModel::onRetryDocument,
        onDeleteDocument = viewModel::onDeleteDocument,
        onRebuildClick = viewModel::onRebuildClick,
    )
}

/**
 * 2026-09-26 ④ A批拆包：主件只留 SettingsTabsPage 骨架 + 挂载；两页签分发拆
 * [KnowledgeDetailTabBody]（weight(1f) 归一 tabModifier 在骨架 ColumnScope 内一次求值下传）、
 * 模型选择弹层拆 [KnowledgeModelSheetHost]。顶部共享 Header（名称框）2026-10-07 退役——
 * 名称迁配置页签第一位，标题改实体名。
 */
@Composable
private fun KnowledgeDetailContent(
    uiState: KnowledgeDetailUiState,
    onBack: () -> Unit,
    onAddFileClick: () -> Unit,
    onTabSelect: (Int) -> Unit,
    onNameChange: (String) -> Unit,
    onEmbeddingModelClick: () -> Unit,
    onRerankModelClick: () -> Unit,
    onRerankClear: () -> Unit,
    onModelSelect: (String) -> Unit,
    onModelSheetDismiss: () -> Unit,
    onTopKChange: (Float) -> Unit,
    onTopKChangeFinished: () -> Unit,
    onThresholdChange: (Float) -> Unit,
    onThresholdChangeFinished: () -> Unit,
    onDimensionsChange: (String) -> Unit,
    onRetryDocument: (String) -> Unit,
    onDeleteDocument: (String) -> Unit,
    onRebuildClick: () -> Unit,
) {
    SettingsTabsPage(
        title = uiState.name.ifBlank { stringResource(R.string.knowledge_detail_title) },
        tabs = listOf(
            stringResource(R.string.knowledge_tab_files),
            stringResource(R.string.knowledge_tab_config),
        ),
        selectedTab = uiState.tab,
        onTabSelect = onTabSelect,
        onBack = onBack,
        horizontalPadding = true,
        topBarActions = {
            if (uiState.tab == 0) {
                IconButton(onClick = onAddFileClick) {
                    Icon(AppIcons.Add, contentDescription = stringResource(R.string.knowledge_add_file))
                }
            }
        },
    ) { animatedTab ->
        val tabModifier = Modifier
            .weight(1f)
            .padding(top = Dimens.spacingM)
        KnowledgeDetailTabBody(
            uiState = uiState,
            tab = animatedTab,
            tabModifier = tabModifier,
            onNameChange = onNameChange,
            onRetryDocument = onRetryDocument,
            onDeleteDocument = onDeleteDocument,
            onRebuildClick = onRebuildClick,
            onEmbeddingModelClick = onEmbeddingModelClick,
            onRerankModelClick = onRerankModelClick,
            onRerankClear = onRerankClear,
            onTopKChange = onTopKChange,
            onTopKChangeFinished = onTopKChangeFinished,
            onThresholdChange = onThresholdChange,
            onThresholdChangeFinished = onThresholdChangeFinished,
            onDimensionsChange = onDimensionsChange,
        )
    }

    KnowledgeModelSheetHost(
        uiState = uiState,
        onModelSelect = onModelSelect,
        onModelSheetDismiss = onModelSheetDismiss,
    )
}

/** 两页签分发：文件页签（列表；添加入口在顶栏右上「+」）/ 配置页签（名称第一位）。 */
@Composable
private fun KnowledgeDetailTabBody(
    uiState: KnowledgeDetailUiState,
    /** 这一份内容对应的页签字号（动画期间离场副本拿旧值、进场副本拿新值）。 */
    tab: Int,
    tabModifier: Modifier,
    onNameChange: (String) -> Unit,
    onRetryDocument: (String) -> Unit,
    onDeleteDocument: (String) -> Unit,
    onRebuildClick: () -> Unit,
    onEmbeddingModelClick: () -> Unit,
    onRerankModelClick: () -> Unit,
    onRerankClear: () -> Unit,
    onTopKChange: (Float) -> Unit,
    onTopKChangeFinished: () -> Unit,
    onThresholdChange: (Float) -> Unit,
    onThresholdChangeFinished: () -> Unit,
    onDimensionsChange: (String) -> Unit,
) {
    if (tab == 0) {
        KnowledgeFilesTab(
            docs = uiState.docs,
            staleCount = uiState.staleCount,
            onRetryDocument = onRetryDocument,
            onDeleteDocument = onDeleteDocument,
            onRebuildClick = onRebuildClick,
            modifier = tabModifier,
        )
    } else {
        KnowledgeConfigTab(
            uiState = uiState,
            onNameChange = onNameChange,
            onEmbeddingModelClick = onEmbeddingModelClick,
            onRerankModelClick = onRerankModelClick,
            onRerankClear = onRerankClear,
            onTopKChange = onTopKChange,
            onTopKChangeFinished = onTopKChangeFinished,
            onThresholdChange = onThresholdChange,
            onThresholdChangeFinished = onThresholdChangeFinished,
            onDimensionsChange = onDimensionsChange,
            modifier = tabModifier,
        )
    }
}

/** 模型选择弹层（嵌入 / 排序共用，清单已按 ModelType 过滤）。 */
@Composable
private fun KnowledgeModelSheetHost(
    uiState: KnowledgeDetailUiState,
    onModelSelect: (String) -> Unit,
    onModelSheetDismiss: () -> Unit,
) {
    val sheet = uiState.modelSheet ?: return
    val embedding = sheet == KnowledgeModelSheet.EMBEDDING
    ModelSelectSheet(
        models = if (embedding) uiState.embeddingModels else uiState.rerankModels,
        currentModelId = if (embedding) uiState.embeddingModelId else uiState.rerankModelId,
        onSelect = onModelSelect,
        onDismiss = onModelSheetDismiss,
    )
}

@Preview(showBackground = true)
@Composable
private fun KnowledgeDetailContentPreview() {
    MineChatTheme {
        KnowledgeDetailContent(
            uiState = KnowledgeDetailUiState(kbId = "kb1", name = "世界观设定"),
            onBack = {},
            onAddFileClick = {},
            onTabSelect = {},
            onNameChange = {},
            onEmbeddingModelClick = {},
            onRerankModelClick = {},
            onRerankClear = {},
            onModelSelect = {},
            onModelSheetDismiss = {},
            onTopKChange = {},
            onTopKChangeFinished = {},
            onThresholdChange = {},
            onThresholdChangeFinished = {},
            onDimensionsChange = {},
            onRetryDocument = {},
            onDeleteDocument = {},
            onRebuildClick = {},
        )
    }
}
