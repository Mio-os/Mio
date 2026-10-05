package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.KnowledgeDocument
import com.mine.minechat.core.model.KnowledgeSearchResult
import kotlinx.coroutines.flow.Flow

/**
 * 知识库索引仓库（导入 / 检索 / 重建 / 统计；接口在此，实现在 core:knowledge 模块）。
 * 检索链（方案 v3.1 §7.2）：query → 绑定库配置 embed → kbId 过滤 + 陈旧块跳过 →
 * 暴力余弦 + 阈值 → 可选 /rerank 精排 → topK。
 * 文本抽取（DocParser）在实现侧：feature 层只经 SAF 读字节，domain 不碰 Context。
 */
interface KnowledgeIndexRepository {

    /** 某库的文档清单（按创建时间倒序，详情页文件 TAB 消费）。 */
    fun documents(kbId: String): Flow<List<KnowledgeDocument>>

    /**
     * 导入文件：抽取文本 → 切块落库（embedding=null）→ 分批 embed → 文档置 READY。
     * 任一步失败不抛异常：文档置 FAILED + failReason（UI 徽标可见，[retryDocument] 可重试）。
     */
    suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray)

    /** 重试失败文档：只补 embedding 为 null 的块（已成功向量保留，方案 §7.1）。 */
    suspend fun retryDocument(docId: String)

    /** 删文档级联删其全部块。 */
    suspend fun deleteDocument(docId: String)

    /**
     * 检索（search_knowledge 工具的唯一入口）：读 [kbId] 的配置五项自足执行。
     * 返回命中 + 诊断统计（[KnowledgeSearchResult]）；库不存在 / 未配嵌入模型 → 空结果。
     * 查询向量化失败（网络/提供商）**抛可读异常**，由工具层 runCatching 转错误文本
     * （聊天链路仍零异常，R1）——绝不把失败吞成「未检索到相关内容」误导模型。
     */
    suspend fun search(kbId: String, query: String): KnowledgeSearchResult

    /** 重建索引：按当前配置重算全库向量（换嵌入模型/维度后手动触发；文本已在库，无需重选文件）。 */
    suspend fun rebuild(kbId: String)

    /** 陈旧块统计（model/dim 与当前配置不一致的已向量块数，文件 TAB「N 块待重建」提示）。 */
    suspend fun staleCount(kbId: String): Int
}
