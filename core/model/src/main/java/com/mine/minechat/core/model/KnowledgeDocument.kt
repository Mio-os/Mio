package com.mine.minechat.core.model

// 知识库文档索引状态：待索引 → 索引中 → 就绪 / 失败（详情页文件 TAB 徽标）
enum class KnowledgeDocumentStatus { PENDING, INDEXING, READY, FAILED }

// 知识库文档（一条 = 一个导入的 txt/md 文件），只留元数据，正文切块进 knowledge_chunk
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
