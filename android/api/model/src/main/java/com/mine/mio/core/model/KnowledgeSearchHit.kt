package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 知识库检索命中（一次 knowledge_search 的一条结果）：text = 块原文，score = 最终得分
@Serializable
data class KnowledgeSearchHit(
    val chunkId: String,
    val docName: String,
    val text: String,
    val score: Float,
)

// /rerank 精排单条结果：index 对应送排候选下标，relevanceScore 相关性得分（降序取 topN）
@Serializable
data class RerankHit(
    val index: Int,
    val relevanceScore: Float,
)

// 知识库检索结果 = 命中 + 诊断统计（空表时工具层按统计拼装可读原因）
@Serializable
data class KnowledgeSearchResult(
    val hits: List<KnowledgeSearchHit> = emptyList(),
    // 本库已向量块总数（含陈旧）
    val embeddedCount: Int = 0,
    // 通过陈旧过滤进入打分的候选数
    val candidateCount: Int = 0,
    // 候选中的最高余弦相似度（无候选为 null）
    val bestScore: Float? = null,
)
