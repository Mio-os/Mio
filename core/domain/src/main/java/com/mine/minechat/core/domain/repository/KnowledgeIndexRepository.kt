package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.KnowledgeDocument
import com.mine.minechat.core.model.KnowledgeSearchResult
import kotlinx.coroutines.flow.Flow

// 知识库索引仓库：导入 / 检索 / 重建 / 统计（实现在 core:knowledge）
interface KnowledgeIndexRepository {

    // 某库的文档清单（按创建时间倒序，详情页文件 TAB 消费）
    fun documents(kbId: String): Flow<List<KnowledgeDocument>>

    // 导入文件：抽取文本 → 切块落库 → 分批 embed → 置 READY；失败置 FAILED + failReason，可经 retryDocument 重试
    suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray)

    // 重试失败文档：只补 embedding 为 null 的块
    suspend fun retryDocument(docId: String)

    // 删文档级联删其全部块
    suspend fun deleteDocument(docId: String)

    // search_knowledge 工具唯一入口：检索并返回命中 + 诊断统计；查询向量化失败抛可读异常
    suspend fun search(kbId: String, query: String): KnowledgeSearchResult

    // 重建索引：按当前配置重算全库向量（换嵌入模型/维度后手动触发）
    suspend fun rebuild(kbId: String)

    // 陈旧块统计（model/dim 与当前配置不一致的已向量块数）
    suspend fun staleCount(kbId: String): Int
}
