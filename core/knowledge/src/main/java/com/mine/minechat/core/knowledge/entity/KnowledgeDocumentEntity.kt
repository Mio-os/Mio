package com.mine.minechat.core.knowledge.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 知识库文档实体，表 `knowledge_document`（方案 §6.2）。
 * 原文件不留存（拍板 4）：正文全文来源 = knowledge_chunk.text，本行只留元数据。
 * 删库级联删文档（FK CASCADE）。
 */
@Entity(
    tableName = "knowledge_document",
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeBaseEntity::class,
            parentColumns = ["id"],
            childColumns = ["kb_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("kb_id")],
)
data class KnowledgeDocumentEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "kb_id") val kbId: String,
    val name: String,
    val mime: String = "text/plain",
    @ColumnInfo(name = "char_count") val charCount: Int = 0,
    @ColumnInfo(name = "chunk_count") val chunkCount: Int = 0,
    /** PENDING / INDEXING / READY / FAILED（KnowledgeDocumentStatus.name）。 */
    val status: String = "PENDING",
    @ColumnInfo(name = "fail_reason") val failReason: String = "",
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
)
