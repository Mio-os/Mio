package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider

/**
 * 文本嵌入客户端（OpenAI 兼容 POST /embeddings，拍板 5：一期仅此格式；实现在 core:network）。
 * [modelName] = 请求体 model 字段；[dimensions] 非空才写进请求体（库配置「向量维度」）。
 * 返回向量数 = [texts] 数、顺序一致；HTTP/解析失败抛异常（调用方 runCatching 转文档 FAILED）。
 * 批量上限由调用方控制（方案 §7.1：每批 ≤64）。
 */
interface EmbeddingRepository {
    suspend fun embed(
        provider: Provider,
        modelName: String,
        texts: List<String>,
        dimensions: Int? = null,
    ): List<FloatArray>
}
