package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 知识库（外挂文档知识库）：助手软引用换绑；含嵌入/排序模型与检索配置（topK/threshold/dimensions）
@Serializable
data class KnowledgeBase(
    val id: String,
    val name: String,
    val embeddingModelId: String = "",
    val rerankModelId: String = "",
    val topK: Int = 5,
    val threshold: Float = 0.5f,
    val dimensions: Int? = null,
    val createdAt: Long = 0L,
)
