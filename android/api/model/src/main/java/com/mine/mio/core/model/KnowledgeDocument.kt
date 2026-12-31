package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 知识库文档索引状态：待索引 → 索引中 → 就绪 / 失败（详情页文件 TAB 徽标）
enum class KnowledgeDocumentStatus { PENDING, INDEXING, READY, FAILED }

// 知识库文档（一条 = 一个导入的 txt/md 文件），列表元数据，原文与索引按文档 ID 独立存取
@Serializable
data class KnowledgeDocument(
    val id: String,
    val kbId: String,
    val name: String,
    val charCount: Int = 0,
    val chunkCount: Int = 0,
    val status: KnowledgeDocumentStatus = KnowledgeDocumentStatus.PENDING,
    val failReason: String = "",
    val createdAt: Long = 0L,
)
