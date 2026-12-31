package com.mine.mio.feature.knowledge.component

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.KnowledgeDocument
import com.mine.mio.core.model.KnowledgeDocumentStatus
import com.mine.mio.feature.knowledge.R
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 文件 TAB 私有尺寸（单文件独用 → 文件顶部集中声明）
private val docIndexingIndicatorSize = 20.dp
private val docIndexingStrokeWidth = 2.dp

@Composable
internal fun KnowledgeFilesTab(
    docs: List<KnowledgeDocument>,
    staleCount: Int,
    onOpenDocument: (KnowledgeDocument) -> Unit,
    onRenameDocument: (String, String) -> Unit,
    onRetryDocument: (String) -> Unit,
    onDeleteDocument: (String) -> Unit,
    onRebuildClick: () -> Unit,
    modifier: Modifier = Modifier,
    docsLoaded: Boolean = true,
) {
    com.mine.mio.core.designsystem.component.LoadableListContent(
        loaded = docsLoaded || staleCount > 0,
        isEmpty = docs.isEmpty() && staleCount == 0,
        emptyText = stringResource(R.string.knowledge_files_empty),
        modifier = modifier,
        skeleton = { com.mine.mio.core.designsystem.component.EntityCardSkeletonList(scrollable = true) },
        emptyContent = {
            EmptyStateHint(
                text = stringResource(R.string.knowledge_files_empty),
                modifier = modifier,
            )
        },
    ) {
        KnowledgeFilesList(
            docs = docs,
            staleCount = staleCount,
            onOpenDocument = onOpenDocument,
            onRenameDocument = onRenameDocument,
            onRetryDocument = onRetryDocument,
            onDeleteDocument = onDeleteDocument,
            onRebuildClick = onRebuildClick,
            modifier = modifier,
        )
    }
}

@Composable
private fun KnowledgeFilesList(
    docs: List<KnowledgeDocument>,
    staleCount: Int,
    onOpenDocument: (KnowledgeDocument) -> Unit,
    onRenameDocument: (String, String) -> Unit,
    onRetryDocument: (String) -> Unit,
    onDeleteDocument: (String) -> Unit,
    onRebuildClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var renameTarget by remember { mutableStateOf<KnowledgeDocument?>(null) }
    var deleteTarget by remember { mutableStateOf<KnowledgeDocument?>(null) }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = LocalSettingsTabsTopInset.current,
            bottom = MaterialTheme.mioBaselines.segmentTabClearance + MaterialTheme.mioSpacing.s,
        ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
    ) {
        if (staleCount > 0) {
            item(key = "stale-notice", contentType = "stale-notice") {
                StaleNotice(staleCount = staleCount, onRebuildClick = onRebuildClick)
            }
        }
        items(docs, key = { it.id }, contentType = { "knowledge-doc" }) { doc ->
            KnowledgeDocumentCard(
                doc = doc,
                onOpen = { onOpenDocument(doc) },
                onRename = { renameTarget = doc },
                onRetry = { onRetryDocument(doc.id) },
                onDelete = { deleteTarget = doc },
            )
        }
    }
    renameTarget?.let { doc ->
        RenameDocumentDialog(
            name = doc.name,
            onDismiss = { renameTarget = null },
            onRename = { newName ->
                renameTarget = null
                onRenameDocument(doc.id, newName)
            },
        )
    }
    deleteTarget?.let { doc ->
        DeleteDocumentDialog(doc.name, onDismiss = { deleteTarget = null }) {
            deleteTarget = null
            onDeleteDocument(doc.id)
        }
    }
}

@Composable
private fun DeleteDocumentDialog(name: String, onDismiss: () -> Unit, onDelete: () -> Unit) {
    ConfirmDeleteDialog(
        title = stringResource(R.string.knowledge_doc_delete_title),
        message = stringResource(R.string.knowledge_doc_delete_message, name),
        onDismiss = onDismiss,
        onConfirm = onDelete,
    )
}

// 陈旧块提示条：换嵌入模型/维度后旧向量不一致会被检索跳过，此处给手动重建入口
@Composable
private fun StaleNotice(staleCount: Int, onRebuildClick: () -> Unit) {
    val shapes = LocalMioStyleKit.current.shapes
    val shape = shapes.shapeFor(shapes.mediumCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaterialTheme.mioSpacing.m, vertical = MaterialTheme.mioSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.knowledge_stale_notice, staleCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.weight(1f),
            )
            MioTextButton(onClick = onRebuildClick) {
                Text(stringResource(R.string.knowledge_rebuild))
            }
        }
    }
}

@Composable
private fun KnowledgeDocumentCard(
    doc: KnowledgeDocument,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    EntityCard(
        title = doc.name,
        subtitle = docSummaryText(doc),
        onClick = onOpen,
        trailing = {
            if (doc.status == KnowledgeDocumentStatus.PENDING || doc.status == KnowledgeDocumentStatus.INDEXING) {
                MioCircularProgressIndicator(
                    modifier = Modifier.size(docIndexingIndicatorSize),
                    strokeWidth = docIndexingStrokeWidth,
                )
            }
            KnowledgeDocumentMenu(
                title = doc.name,
                canRetry = doc.status == KnowledgeDocumentStatus.FAILED && doc.chunkCount > 0,
                onRename = onRename,
                onRetry = onRetry,
                onDelete = onDelete,
            )
        },
    )
}

@Composable
private fun RenameDocumentDialog(name: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var draft by remember(name) { mutableStateOf(name) }
    TextInputDialog(
        title = stringResource(R.string.knowledge_doc_rename),
        value = draft,
        onValueChange = { draft = it },
        confirmLabel = stringResource(R.string.knowledge_doc_rename),
        confirmEnabled = draft.isNotBlank() && draft.trim() != name,
        onDismiss = onDismiss,
        onConfirm = { onRename(draft.trim()) },
    )
}

// 摘要行：失败显示原因，其余显示「字符 · 块数 · 状态」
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
    MioTheme {
        KnowledgeFilesTab(
            docs = listOf(
                KnowledgeDocument(id = "d1", kbId = "kb1", name = "世界观设定.txt", charCount = 12400, chunkCount = 18, status = KnowledgeDocumentStatus.READY),
                KnowledgeDocument(id = "d2", kbId = "kb1", name = "角色背景.md", status = KnowledgeDocumentStatus.INDEXING),
                KnowledgeDocument(id = "d3", kbId = "kb1", name = "坏文件.txt", status = KnowledgeDocumentStatus.FAILED, failReason = "嵌入请求失败 401：invalid api key"),
            ),
            staleCount = 6,
            onOpenDocument = {},
            onRenameDocument = { _, _ -> },
            onRetryDocument = {},
            onDeleteDocument = {},
            onRebuildClick = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
