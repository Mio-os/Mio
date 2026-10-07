package com.mine.minechat.feature.knowledge.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SwipeDeleteCard
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.KnowledgeDocument
import com.mine.minechat.core.model.KnowledgeDocumentStatus
import com.mine.minechat.feature.knowledge.R

// 文件 TAB 私有尺寸（design/claude/ui-rules.md §3.7：单文件独用 → 文件顶部集中声明）
private val docIndexingIndicatorSize = 20.dp
private val docIndexingStrokeWidth = 2.dp
private val addFileIconSize = 18.dp
private val addFileTextGap = 4.dp

/**
 * 文件 TAB：区块头（左文档计数 + 右「添加文件」钮，CustomThemeHeaderRow 同构——2026-10-07
 * 用户拍板，迁自底部通栏钮〔与悬浮页签药丸 Z 轴重叠被压住〕）+ 陈旧块提示（可重建）+
 * 文档卡片列表（滑动删除，失败可重试）。无状态纯渲染，事件全部回调上抛。
 */
@Composable
internal fun KnowledgeFilesTab(
    docs: List<KnowledgeDocument>,
    staleCount: Int,
    onRetryDocument: (String) -> Unit,
    onDeleteDocument: (String) -> Unit,
    onRebuildClick: () -> Unit,
    onAddFileClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Text(
                text = stringResource(R.string.knowledge_summary_docs, docs.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(onClick = onAddFileClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = null,
                    modifier = Modifier.size(addFileIconSize),
                )
                Spacer(Modifier.width(addFileTextGap))
                Text(stringResource(R.string.knowledge_add_file))
            }
        }
        // 空态双轴居中（2026-10-02 统一批）：宿主经 weight(1f) 给足有界高度；区块头常驻
        // （空态也要够得着添加入口），EmptyStateHint 在剩余空间居中（工作环境 FilesTab 同款）
        if (docs.isEmpty() && staleCount == 0) {
            EmptyStateHint(
                text = stringResource(R.string.knowledge_files_empty),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = Dimens.segmentTabClearance),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                if (staleCount > 0) {
                    StaleNotice(staleCount = staleCount, onRebuildClick = onRebuildClick)
                }
                docs.forEach { doc ->
                    SwipeDeleteCard(onDelete = { onDeleteDocument(doc.id) }) {
                        KnowledgeDocumentCard(doc = doc, onRetry = { onRetryDocument(doc.id) })
                    }
                }
                Spacer(modifier = Modifier.height(Dimens.spacingS))
            }
        }
    }
}

/** 陈旧块提示条：换嵌入模型/维度后旧向量与配置不一致，检索会被跳过，此处给出手动重建入口。 */
@Composable
private fun StaleNotice(staleCount: Int, onRebuildClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceBright)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.knowledge_stale_notice, staleCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRebuildClick) {
                Text(stringResource(R.string.knowledge_rebuild))
            }
        }
    }
}

/** 文档卡片：名称 + 状态摘要行；索引中转圈、失败给重试按钮、就绪无尾件（滑动删除）。 */
@Composable
private fun KnowledgeDocumentCard(
    doc: KnowledgeDocument,
    onRetry: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceBright)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.entityCardPadding),
            horizontalArrangement = Arrangement.spacedBy(Dimens.entityCardContentGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = doc.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = docSummaryText(doc),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (doc.status == KnowledgeDocumentStatus.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when (doc.status) {
                KnowledgeDocumentStatus.PENDING, KnowledgeDocumentStatus.INDEXING -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(docIndexingIndicatorSize),
                        strokeWidth = docIndexingStrokeWidth,
                    )
                }
                KnowledgeDocumentStatus.FAILED -> {
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.knowledge_doc_retry))
                    }
                }
                KnowledgeDocumentStatus.READY -> Unit
            }
        }
    }
}

/** 摘要行：失败显示原因，其余显示「字符 · 块数 · 状态」。 */
@Composable
private fun docSummaryText(doc: KnowledgeDocument): String {
    if (doc.status == KnowledgeDocumentStatus.FAILED) {
        return doc.failReason.ifBlank { stringResource(R.string.knowledge_doc_status_failed) }
    }
    return stringResource(
        R.string.knowledge_doc_summary,
        doc.charCount,
        doc.chunkCount,
        statusText(doc.status),
    )
}

@Composable
private fun statusText(status: KnowledgeDocumentStatus): String = when (status) {
    KnowledgeDocumentStatus.PENDING -> stringResource(R.string.knowledge_doc_status_pending)
    KnowledgeDocumentStatus.INDEXING -> stringResource(R.string.knowledge_doc_status_indexing)
    KnowledgeDocumentStatus.READY -> stringResource(R.string.knowledge_doc_status_ready)
    KnowledgeDocumentStatus.FAILED -> stringResource(R.string.knowledge_doc_status_failed)
}

@Preview(showBackground = true)
@Composable
private fun KnowledgeFilesTabPreview() {
    MineChatTheme {
        KnowledgeFilesTab(
            docs = listOf(
                KnowledgeDocument(id = "d1", kbId = "kb1", name = "世界观设定.txt", charCount = 12400, chunkCount = 18, status = KnowledgeDocumentStatus.READY),
                KnowledgeDocument(id = "d2", kbId = "kb1", name = "角色背景.md", status = KnowledgeDocumentStatus.INDEXING),
                KnowledgeDocument(id = "d3", kbId = "kb1", name = "坏文件.txt", status = KnowledgeDocumentStatus.FAILED, failReason = "嵌入请求失败 401：invalid api key"),
            ),
            staleCount = 6,
            onRetryDocument = {},
            onDeleteDocument = {},
            onRebuildClick = {},
            onAddFileClick = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
