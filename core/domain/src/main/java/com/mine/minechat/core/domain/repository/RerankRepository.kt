package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.RerankHit

/**
 * 排序（精排）客户端（OpenAI 兼容风格 POST /rerank：{model, query, documents, top_n}，
 * Jina / SiliconFlow 同款格式，方案 §11.1；实现在 core:network）。
 * 返回按 relevanceScore 降序的 [RerankHit]（index 对应 [documents] 下标）；
 * 失败抛异常，调用方降级为纯向量结果（精排是可选增强，不配置 = 零调用）。
 */
interface RerankRepository {
    suspend fun rerank(
        provider: Provider,
        modelName: String,
        query: String,
        documents: List<String>,
        topN: Int,
    ): List<RerankHit>
}
