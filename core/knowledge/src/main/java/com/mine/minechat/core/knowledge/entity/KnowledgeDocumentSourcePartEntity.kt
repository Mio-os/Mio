package com.mine.minechat.core.knowledge.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

// 保留导入字节。分段存储让单行大小始终低于 CursorWindow 上限。
@Entity(
    tableName = "knowledge_document_source",
    primaryKeys = ["doc_id", "part"],
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeDocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["doc_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class KnowledgeDocumentSourcePartEntity(
    @ColumnInfo(name = "doc_id") val docId: String,
    val part: Int,
    val content: ByteArray,
)
