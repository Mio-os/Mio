package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.KnowledgeDocument
import com.mine.minechat.core.model.KnowledgeSearchResult
import kotlinx.coroutines.flow.Flow

data class KnowledgeDocumentSource(val name: String, val text: String)

// 知识库文档及索引操作（实现在 core:knowledge）
interface KnowledgeIndexRepository {

    // 某库的文档清单（按创建时间正序，详情页文件 TAB 消费）
    fun documents(kbId: String): Flow<List<KnowledgeDocument>>

    suspend fun readDocumentSource(docId: String): KnowledgeDocumentSource?

    suspend fun renameDocument(docId: String, name: String)

    // 导入文件：保存原文与切块，再分批向量化。
    suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray)

    // 重试失败文档：只补 embedding 为 null 的块
    suspend fun retryDocument(docId: String)

    // 删文档级联删除原文和全部切块及向量
    suspend fun deleteDocument(docId: String)

    // search_knowledge 工具唯一入口：检索并返回命中 + 诊断统计；查询向量化失败抛可读异常
    suspend fun search(kbId: String, query: String): KnowledgeSearchResult

    // 重建索引：按当前配置重算全库向量（换嵌入模型/维度后手动触发）
    suspend fun rebuild(kbId: String)

    // 陈旧块统计（model/dim 与当前配置不一致的已向量块数）
    suspend fun staleCount(kbId: String): Int
}
