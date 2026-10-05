package com.mine.minechat.feature.knowledge

import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.KnowledgeDocumentStatus

/** 单个知识库的列表摘要：实体 + 文档统计（用于卡片副标题与删除弹窗文案）。 */
data class KnowledgeSummary(
    val knowledgeBase: KnowledgeBase,
    val docCount: Int = 0,
    val indexingCount: Int = 0,
    val failedCount: Int = 0,
) {
    /** 是否存在未就绪文档（索引中/待索引），用于摘要行状态着色。 */
    val hasIndexing: Boolean get() = indexingCount > 0
    val hasFailed: Boolean get() = failedCount > 0
}

/** 知识库列表页 UI 状态。 */
data class KnowledgeBaseUiState(
    val summaries: List<KnowledgeSummary> = emptyList(),
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val deleteTarget: KnowledgeSummary? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}

/** 由文档状态列表折叠出摘要计数。 */
internal fun KnowledgeBase.toSummary(
    statuses: List<KnowledgeDocumentStatus>,
): KnowledgeSummary = KnowledgeSummary(
    knowledgeBase = this,
    docCount = statuses.size,
    indexingCount = statuses.count { it == KnowledgeDocumentStatus.INDEXING || it == KnowledgeDocumentStatus.PENDING },
    failedCount = statuses.count { it == KnowledgeDocumentStatus.FAILED },
)
