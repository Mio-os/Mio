package com.mine.minechat.core.model

/**
 * 知识库检索命中（一次 search_knowledge 的一条结果）。
 * [text] = 块原文（工具结果直接拼进回传文本）；[score] = 最终得分（精排后为 rerank 相关性，否则余弦）。
 */
data class KnowledgeSearchHit(
    val chunkId: String,
    val docName: String,
    val text: String,
    val score: Float,
)

/** /rerank 精排单条结果：[index] 对应送排候选下标，[relevanceScore] 相关性得分（降序取 topN）。 */
data class RerankHit(
    val index: Int,
    val relevanceScore: Float,
)

/**
 * 知识库检索结果 = 命中 + 诊断统计（2026-09-17 验收修正：空表不再与失败/陈旧混淆）。
 * 空表时工具层按统计拼装可读原因：[embeddedCount]=0 → 无已向量块；
 * [candidateCount]=0 → 全部陈旧被跳过（待重建）；否则 → 全部低于阈值（[bestScore] 给出最高分）。
 */
data class KnowledgeSearchResult(
    val hits: List<KnowledgeSearchHit> = emptyList(),
    /** 本库已向量块总数（含陈旧）。 */
    val embeddedCount: Int = 0,
    /** 通过陈旧过滤（model/dim 与当前配置一致）进入打分的候选数。 */
    val candidateCount: Int = 0,
    /** 候选中的最高余弦相似度（无候选为 null）。 */
    val bestScore: Float? = null,
)
