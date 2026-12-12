package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.Provider

// 嵌入语义角色：区分文档入库与查询检索，适配 NVIDIA NIM / Cohere / Jina 等非对称嵌入模型
enum class EmbeddingInputType(val wireValue: String) {
    PASSAGE("passage"),
    QUERY("query"),
}

// 文本嵌入客户端：OpenAI 兼容 POST /embeddings（实现在 core:network），返回向量数与 texts 一一对应
// dimensions 非空才写入请求体；批量上限由调用方控制
interface EmbeddingRepository {
    suspend fun embed(
        provider: Provider,
        modelName: String,
        texts: List<String>,
        dimensions: Int? = null,
    ): List<FloatArray>

    suspend fun embed(
        provider: Provider,
        modelName: String,
        texts: List<String>,
        dimensions: Int? = null,
        inputType: EmbeddingInputType?,
    ): List<FloatArray> = embed(provider, modelName, texts, dimensions)
}
