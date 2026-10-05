package com.mine.minechat.core.model

/** 知识库文档索引状态：待索引 → 索引中 → 就绪 / 失败（详情页文件 TAB 徽标）。 */
enum class KnowledgeDocumentStatus { PENDING, INDEXING, READY, FAILED }

/**
 * 知识库文档（一条 = 一个导入的 txt/md 文件）。
 * 原文件不留存（拍板 4）：正文已切块进 knowledge_chunk（chunk.text = 全文来源），文档行只留元数据。
 * [status] = FAILED 时 [failReason] 给人看的失败原因（嵌入接口报错等）。
 */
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
