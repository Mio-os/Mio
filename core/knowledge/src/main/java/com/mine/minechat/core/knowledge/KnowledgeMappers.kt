package com.mine.minechat.core.knowledge

import com.mine.minechat.core.knowledge.entity.KnowledgeBaseEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeDocumentEntity
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.KnowledgeDocument
import com.mine.minechat.core.model.KnowledgeDocumentStatus

// 实体 ↔ 领域模型映射（knowledge.db 桶内私有，同 core:repository Mappers 套路）。

internal fun KnowledgeBaseEntity.toDomain(): KnowledgeBase = KnowledgeBase(
    id = id,
    name = name,
    embeddingModelId = embeddingModelId,
    rerankModelId = rerankModelId,
    topK = topK,
    threshold = threshold,
    dimensions = dimensions,
    createdAt = createdAt,
)

internal fun KnowledgeBase.toEntity(): KnowledgeBaseEntity = KnowledgeBaseEntity(
    id = id,
    name = name,
    embeddingModelId = embeddingModelId,
    rerankModelId = rerankModelId,
    topK = topK,
    threshold = threshold,
    dimensions = dimensions,
    createdAt = createdAt,
)

internal fun KnowledgeDocumentEntity.toDomain(): KnowledgeDocument = KnowledgeDocument(
    id = id,
    kbId = kbId,
    name = name,
    charCount = charCount,
    chunkCount = chunkCount,
    // 未知枚举值兜底 PENDING（库版本前滚时的防御，不崩 UI）
    status = runCatching { KnowledgeDocumentStatus.valueOf(status) }.getOrDefault(KnowledgeDocumentStatus.PENDING),
    failReason = failReason,
    createdAt = createdAt,
)
