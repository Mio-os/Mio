package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.RerankHit

// 精排（rerank）客户端接口（实现在 core:network）：按相关性重排文档，失败抛异常由调用方降级
interface RerankRepository {
    suspend fun rerank(
        provider: Provider,
        modelName: String,
        query: String,
        documents: List<String>,
        topN: Int,
    ): List<RerankHit>
}
