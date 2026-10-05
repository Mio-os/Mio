package com.mine.minechat.core.model

/**
 * 知识库（RAG 形态 A · 外挂文档知识库）：助手经 [Assistant.knowledgeBaseId] 软引用换绑（酒馆式）。
 * 检索配置五项（详情页·配置 TAB）：
 *  - [embeddingModelId] 嵌入模型 id（必选，"" = 未配置 → 检索/导入不可用，工具报可读错误）；
 *  - [rerankModelId] 排序模型 id（可选，"" = 不做 /rerank 精排，零额外调用）；
 *  - [topK] 返回条数（默认 5）；[threshold] 相似度阈值（默认 0.5，余弦低于此值的块不进结果）；
 *  - [dimensions] 向量维度（null = 请求体不传 dimensions 参数）。
 * 嵌入/排序模型均为软引用：删模型不动此列，用时查不到 → 可读错误（对齐 [Assistant.presetId] 先例）。
 */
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
