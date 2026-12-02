package com.mine.mio.core.knowledge.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 知识块实体（knowledge_chunk 表）：重建索引用 text 再向量化，embedding/model/dim 与库配置
// 不一致即陈旧块（检索跳过）；kb_id 反范式冗余自 knowledge_document 以免除检索热路径 JOIN。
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
    @ColumnInfo(name = "kb_id") val kbId: String,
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
            text == other.text && embedding.contentEquals(other.embedding) &&
            model == other.model && dim == other.dim && createdAt == other.createdAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + (embedding?.contentHashCode() ?: 0)
        return result
    }
}
