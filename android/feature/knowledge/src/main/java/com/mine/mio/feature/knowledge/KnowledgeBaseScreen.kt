package com.mine.mio.feature.knowledge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.feature.knowledge.component.KnowledgeActionSheet
import com.mine.mio.feature.knowledge.component.KnowledgeCreateDialog
import org.koin.androidx.compose.koinViewModel
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 知识库列表页薄壳：注入 + 收集 + 转交，UI 在 KnowledgeBaseScreenContent；
// 右上角加号 → 起名创建；卡片三点 → 动作弹层（删除转确认弹窗）
@Composable
fun KnowledgeBaseScreen(
    viewModel: KnowledgeBaseViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onKnowledgeBaseClick: (KnowledgeBase) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(viewModel, snackbar) { viewModel.events.collect { snackbar.show(it) } }
    KnowledgeBaseScreenContent(
        uiState = uiState,
        onBack = onBack,
        onKnowledgeBaseClick = onKnowledgeBaseClick,
        onCreateClick = viewModel::onCreateClick,
        onCreateNameChange = viewModel::onCreateNameChange,
        onDialogDismiss = viewModel::onDialogDismiss,
        onCreateConfirm = viewModel::onCreateConfirm,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
    )
}

// 列表页主体：SettingsPage 骨架 + 顶栏加号 + 列表体 + 新建/删除弹窗
@Composable
private fun KnowledgeBaseScreenContent(
    uiState: KnowledgeBaseUiState,
    onBack: () -> Unit,
    onKnowledgeBaseClick: (KnowledgeBase) -> Unit,
    onCreateClick: () -> Unit,
    onCreateNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteRequest: (KnowledgeSummary) -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<KnowledgeSummary?>(null) }
    SettingsPage(
        title = stringResource(R.string.knowledge_title),
        onBack = onBack,
        topBarActions = {
            MioIconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                    contentDescription = stringResource(R.string.knowledge_create_title),
                )
            }
        },
        contentScrollable = !uiState.loaded || uiState.summaries.isNotEmpty(),
    ) {
        KnowledgeBaseList(
            summaries = uiState.summaries,
            loaded = uiState.loaded,
            onKnowledgeBaseClick = onKnowledgeBaseClick,
            onMoreClick = { menuFor = it },
        )
    }

    menuFor?.let { target ->
        KnowledgeActionSheet(
            summary = target,
            onDelete = {
                onDeleteRequest(target)
                menuFor = null
            },
            onDismiss = { menuFor = null },
        )
    }
    KnowledgeBaseDialogs(
        uiState = uiState,
        onCreateNameChange = onCreateNameChange,
        onDialogDismiss = onDialogDismiss,
        onCreateConfirm = onCreateConfirm,
        onDeleteConfirm = onDeleteConfirm,
    )
}

// 列表体：空态 EmptyStateHint 双轴居中 / 知识库卡片列（副题 = 摘要行，三点转动作弹层）
@Composable
private fun KnowledgeBaseList(
    summaries: List<KnowledgeSummary>,
    loaded: Boolean,
    onKnowledgeBaseClick: (KnowledgeBase) -> Unit,
    onMoreClick: (KnowledgeSummary) -> Unit,
) {
    com.mine.mio.core.designsystem.component.LoadableListContent(
        loaded = loaded,
        isEmpty = summaries.isEmpty(),
        emptyText = stringResource(R.string.knowledge_empty),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
            summaries.forEach { summary ->
                EntityCard(
                    title = summary.knowledgeBase.name,
                    subtitle = knowledgeSummaryText(summary),
                    onClick = { onKnowledgeBaseClick(summary.knowledgeBase) },
                    onMore = { onMoreClick(summary) },
                )
            }
        }
    }
}

// 新建弹窗 + 删除确认弹窗（状态全来自 uiState，关闭共用 onDialogDismiss）
@Composable
private fun KnowledgeBaseDialogs(
    uiState: KnowledgeBaseUiState,
    onCreateNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    if (uiState.showCreateDialog) {
        KnowledgeCreateDialog(
            name = uiState.createName,
            canSubmit = uiState.canCreate,
            onNameChange = onCreateNameChange,
            onDismiss = onDialogDismiss,
            onConfirm = onCreateConfirm,
        )
    }
    uiState.deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.knowledge_delete_title),
            message = stringResource(
                R.string.knowledge_delete_message,
                target.knowledgeBase.name,
                target.docCount,
            ),
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteConfirm,
        )
    }
}

// 摘要行：「N 个文档」恒显，索引中/失败计数按需追加
@Composable
private fun knowledgeSummaryText(summary: KnowledgeSummary): String = buildList {
    add(stringResource(R.string.knowledge_summary_docs, summary.docCount))
    if (summary.hasIndexing) add(stringResource(R.string.knowledge_summary_indexing, summary.indexingCount))
    if (summary.hasFailed) add(stringResource(R.string.knowledge_summary_failed, summary.failedCount))
}.joinToString(" · ")

@Preview(showBackground = true)
@Composable
private fun KnowledgeBaseScreenEmptyPreview() {
    MioTheme {
        KnowledgeBaseScreenContent(
            uiState = KnowledgeBaseUiState(),
            onBack = {},
            onKnowledgeBaseClick = {},
            onCreateClick = {},
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun KnowledgeBaseScreenListPreview() {
    MioTheme {
        KnowledgeBaseScreenContent(
            uiState = KnowledgeBaseUiState(
                summaries = listOf(
                    KnowledgeSummary(knowledgeBase = KnowledgeBase(id = "kb1", name = "世界观设定"), docCount = 3),
                    KnowledgeSummary(
                        knowledgeBase = KnowledgeBase(id = "kb2", name = "参考资料"),
                        docCount = 5,
                        indexingCount = 1,
                        failedCount = 2,
                    ),
                ),
            ),
            onBack = {},
            onKnowledgeBaseClick = {},
            onCreateClick = {},
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
