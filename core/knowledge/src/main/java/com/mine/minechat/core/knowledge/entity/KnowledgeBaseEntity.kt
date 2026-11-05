package com.mine.minechat.core.knowledge.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

// 知识库实体（knowledge_base 表）：对齐 domain KnowledgeBase，嵌入/排序模型为软引用 id。
@Entity(tableName = "knowledge_base")
data class KnowledgeBaseEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "embedding_model_id") val embeddingModelId: String = "",
    @ColumnInfo(name = "rerank_model_id") val rerankModelId: String = "",
    @ColumnInfo(name = "top_k") val topK: Int = 5,
    val threshold: Float = 0.5f,
    // 向量维度；null = 用模型原生维度。
    val dimensions: Int? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
)
