package com.mine.minechat.core.knowledge.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 知识块实体，表 `knowledge_chunk`（两形态通用，方案 §6.3）：
 * kbId 归形态 A（文档库，一期**非空**；形态 B 聊天记忆 null）；
 * sourceType DOCUMENT（一期）/ CHAT（预留）；scopeType/scopeId/role 为形态 B 正交预留。
 * [text] = 切块正文即全文来源（重试/重建从此文本再向量化，不依赖原文件）；
 * [embedding] 可空 = 待向量化（失败重试只补缺失向量）；[model]/[dim] 与库当前配置
 * 不一致的块 = 陈旧块，检索时跳过、文件 TAB 提示待重建。
 */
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
    /** FloatArray 序列化（小端 4B/维，EmbeddingCodec）；null = 待向量化。 */
    val embedding: ByteArray? = null,
    /** 产出向量的 embedding 模型 id（null = 尚未向量化）。 */
    val model: String? = null,
    val dim: Int? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
) {
    // ByteArray 参与主判等：Room 实体惯例，补写 equals/hashCode 消除告警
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
