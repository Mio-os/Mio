package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider

// 文本嵌入客户端：OpenAI 兼容 POST /embeddings（实现在 core:network），返回向量数与 texts 一一对应
// dimensions 非空才写入请求体；批量上限由调用方控制
interface EmbeddingRepository {
    suspend fun embed(
        provider: Provider,
        modelName: String,
        texts: List<String>,
        dimensions: Int? = null,
    ): List<FloatArray>
}
