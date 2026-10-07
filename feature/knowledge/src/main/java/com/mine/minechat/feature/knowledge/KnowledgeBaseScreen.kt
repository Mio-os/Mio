package com.mine.minechat.feature.knowledge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.feature.knowledge.component.KnowledgeActionSheet
import com.mine.minechat.feature.knowledge.component.KnowledgeCreateDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 知识库列表页（薄壳）：注入 + 收集 + 转交，UI 在 [KnowledgeBaseScreenContent]。
 * 右上角加号 → 起名创建（对齐提供商列表页交互）；卡片三点 → 动作弹层（删除转确认弹窗，
 * EntityActionSheet 全项目唯一标准——2026-10-07 用户拍板收编直连捷径）。
 */
@Composable
fun KnowledgeBaseScreen(
    viewModel: KnowledgeBaseViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onKnowledgeBaseClick: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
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

/**
 * 2026-09-26 ④ A批拆包：主件只留 SettingsPage 骨架 + 顶栏加号 + 挂载；列表体拆
 * [KnowledgeBaseList]、新建/删除两弹窗拆 [KnowledgeBaseDialogs]（ProviderListDialogs 同款归置）。
 */
@Composable
private fun KnowledgeBaseScreenContent(
    uiState: KnowledgeBaseUiState,
    onBack: () -> Unit,
    onKnowledgeBaseClick: (String) -> Unit,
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
            IconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.knowledge_create_title),
                )
            }
        },
        contentScrollable = uiState.summaries.isNotEmpty(),
    ) {
        KnowledgeBaseList(
            summaries = uiState.summaries,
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

/** 列表体：空态 EmptyStateHint 双轴居中（骨架 contentScrollable 已随空态关滚动）/ 知识库卡片列
 *  （副题 = 摘要行，三点转动作弹层）。 */
@Composable
private fun KnowledgeBaseList(
    summaries: List<KnowledgeSummary>,
    onKnowledgeBaseClick: (String) -> Unit,
    onMoreClick: (KnowledgeSummary) -> Unit,
) {
    if (summaries.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.knowledge_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            summaries.forEach { summary ->
                EntityCard(
                    title = summary.knowledgeBase.name,
                    subtitle = knowledgeSummaryText(summary),
                    onClick = { onKnowledgeBaseClick(summary.knowledgeBase.id) },
                    onMore = { onMoreClick(summary) },
                )
            }
        }
    }
}

/** 新建弹窗 + 删除确认弹窗（状态全部来自 uiState，关闭共用 onDialogDismiss）。 */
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

/** 摘要行：「N 个文档」恒显，索引中/失败计数按需追加（列表卡 EntityCard subtitle 用）。 */
@Composable
private fun knowledgeSummaryText(summary: KnowledgeSummary): String = buildList {
    add(stringResource(R.string.knowledge_summary_docs, summary.docCount))
    if (summary.hasIndexing) add(stringResource(R.string.knowledge_summary_indexing, summary.indexingCount))
    if (summary.hasFailed) add(stringResource(R.string.knowledge_summary_failed, summary.failedCount))
}.joinToString(" · ")

@Preview(showBackground = true)
@Composable
private fun KnowledgeBaseScreenEmptyPreview() {
    MineChatTheme {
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
    MineChatTheme {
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
