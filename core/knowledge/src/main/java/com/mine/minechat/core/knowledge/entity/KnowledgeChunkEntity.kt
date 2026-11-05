package com.mine.minechat.core.knowledge.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 知识块实体（knowledge_chunk 表）：text 为全文来源（重建索引从此再向量化），embedding/model/dim 与库配置
// 不一致即陈旧块（检索跳过）；kbId 归文档库，形态 B（聊天记忆）字段为预留。
@Entity(
    tableName = "knowledge_chunk",
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeDocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["doc_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("doc_id"), Index("kb_id")],
)
data class KnowledgeChunkEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "doc_id") val docId: String,
    @ColumnInfo(name = "kb_id") val kbId: String? = null,
    @ColumnInfo(name = "source_type") val sourceType: String = "DOCUMENT",
    @ColumnInfo(name = "scope_type") val scopeType: String = "GLOBAL",
    @ColumnInfo(name = "scope_id") val scopeId: String? = null,
    val role: String? = null,
    val text: String,
    // 向量 BLOB（小端 4B/维）；null = 待向量化。
    val embedding: ByteArray? = null,
    // 产出向量的嵌入模型 id；null = 尚未向量化。
    val model: String? = null,
    val dim: Int? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
) {
    // ByteArray 参与判等（Room 实体惯例）。
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is KnowledgeChunkEntity) return false
        return id == other.id && docId == other.docId && kbId == other.kbId &&
            sourceType == other.sourceType && scopeType == other.scopeType &&
            scopeId == other.scopeId && role == other.role && text == other.text &&
            embedding.contentEquals(other.embedding) && model == other.model &&
            dim == other.dim && createdAt == other.createdAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + (embedding?.contentHashCode() ?: 0)
        return result
    }
}
