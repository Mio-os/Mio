package com.mine.mio.feature.knowledge

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.KnowledgeDocument
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.knowledge.component.KnowledgeConfigTab
import com.mine.mio.feature.knowledge.component.KnowledgeFilesTab
import com.mine.mio.feature.knowledge.component.importMimeTypes
import com.mine.mio.feature.knowledge.component.readImportFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 知识库详情页薄壳：「文件 / 配置」两页签，添加文件 = 顶栏右上「+」（仅文件页签）；
// 名称在配置页签第一位，顶栏标题 = 实体名。SAF 多选导入，逐文件读字节转交 ViewModel。
// fallback = 列表页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun KnowledgeDetailScreen(
    kbId: String,
    fallback: KnowledgeBase? = null,
    onBack: () -> Unit = {},
    onOpenDocument: (KnowledgeDocument) -> Unit = {},
    viewModel: KnowledgeDetailViewModel = koinViewModel(),
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    LaunchedEffect(kbId) { viewModel.load(kbId) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(viewModel, snackbar) { viewModel.events.collect { snackbar.show(it) } }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                for (uri in uris) {
                    val file = try {
                        withContext(Dispatchers.IO) { context.readImportFile(uri) }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        MineLog.w("KnowledgeDetail", "导入知识库文档失败: uri=$uri", e)
                        snackbar.show(e.message ?: "读取导入文档失败", AppSnackbarType.Error)
                        null
                    }
                    if (file != null) {
                        viewModel.onImportFile(file.name, file.mime, file.bytes)
                    }
                }
            }
        }
    }
    KnowledgeDetailContent(
        uiState = uiState,
        onBack = onBack,
        onAddFileClick = { importLauncher.launch(importMimeTypes) },
        onTabSelect = viewModel::onTabSelect,
        onNameChange = viewModel::onNameChange,
        onEmbeddingModelSelect = viewModel::onEmbeddingModelSelect,
        onRerankModelSelect = viewModel::onRerankModelSelect,
        onTopKChange = viewModel::onTopKChange,
        onTopKChangeFinished = viewModel::onTopKChangeFinished,
        onThresholdChange = viewModel::onThresholdChange,
        onThresholdChangeFinished = viewModel::onThresholdChangeFinished,
        onDimensionsChange = viewModel::onDimensionsChange,
        filesContent = { modifier ->
            KnowledgeFilesTab(
                docs = uiState.docs,
                docsLoaded = uiState.docsLoaded,
                staleCount = uiState.staleCount,
                onOpenDocument = onOpenDocument,
                onRenameDocument = viewModel::onRenameDocument,
                onRetryDocument = viewModel::onRetryDocument,
                onDeleteDocument = viewModel::onDeleteDocument,
                onRebuildClick = viewModel::onRebuildClick,
                modifier = modifier,
            )
        },
    )
}

// 详情页主体：SettingsTabsPage 骨架 + 两页签分发 + 模型选择弹层
@Composable
private fun KnowledgeDetailContent(
    uiState: KnowledgeDetailUiState,
    onBack: () -> Unit,
    onAddFileClick: () -> Unit,
    onTabSelect: (Int) -> Unit,
    onNameChange: (String) -> Unit,
    onEmbeddingModelSelect: (String) -> Unit,
    onRerankModelSelect: (String) -> Unit,
    onTopKChange: (Float) -> Unit,
    onTopKChangeFinished: () -> Unit,
    onThresholdChange: (Float) -> Unit,
    onThresholdChangeFinished: () -> Unit,
    onDimensionsChange: (String) -> Unit,
    filesContent: @Composable (Modifier) -> Unit,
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
        topBarActions = {
            if (uiState.tab == 0) {
                MioIconButton(onClick = onAddFileClick) {
                    Icon(LocalMioIconPack.current.resolve(MioIconKey.Add), contentDescription = stringResource(R.string.knowledge_add_file))
                }
            }
        },
    ) { animatedTab ->
        val tabModifier = Modifier
            .weight(1f)
            .padding(horizontal = MaterialTheme.mioBaselines.pageSideInset)
            .padding(top = MaterialTheme.mioSpacing.m)
        if (animatedTab == 0) {
            filesContent(tabModifier)
        } else {
            KnowledgeConfigTab(
                uiState = uiState,
                onNameChange = onNameChange,
                onEmbeddingModelSelect = onEmbeddingModelSelect,
                onRerankModelSelect = onRerankModelSelect,
                onTopKChange = onTopKChange,
                onTopKChangeFinished = onTopKChangeFinished,
                onThresholdChange = onThresholdChange,
                onThresholdChangeFinished = onThresholdChangeFinished,
                onDimensionsChange = onDimensionsChange,
                modifier = tabModifier,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun KnowledgeDetailContentPreview() {
    MioTheme {
        KnowledgeDetailContent(
            uiState = KnowledgeDetailUiState(kbId = "kb1", name = "世界观设定"),
            onBack = {},
            onAddFileClick = {},
            onTabSelect = {},
            onNameChange = {},
            onEmbeddingModelSelect = {},
            onRerankModelSelect = {},
            onTopKChange = {},
            onTopKChangeFinished = {},
            onThresholdChange = {},
            onThresholdChangeFinished = {},
            onDimensionsChange = {},
            filesContent = { modifier ->
                KnowledgeFilesTab(
                    docs = emptyList(),
                    staleCount = 0,
                    onOpenDocument = {},
                    onRenameDocument = { _, _ -> },
                    onRetryDocument = {},
                    onDeleteDocument = {},
                    onRebuildClick = {},
                    modifier = modifier,
                )
            },
        )
    }
}
