package com.mine.minechat.core.knowledge.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Insert
import com.mine.minechat.core.knowledge.entity.KnowledgeDocumentEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeDocumentSourcePartEntity
import kotlinx.coroutines.flow.Flow

// 知识库文档 DAO：某库文档清单（UI 观察流）+ 单文档读写（导入/重试管线用）。
@Dao
interface KnowledgeDocumentDao {

    // 创建顺序：旧在上、新建排下面。
    @Query("SELECT * FROM knowledge_document WHERE kb_id = :kbId ORDER BY created_at ASC")
    fun observeByKb(kbId: String): Flow<List<KnowledgeDocumentEntity>>

    @Query("SELECT * FROM knowledge_document WHERE kb_id = :kbId ORDER BY created_at")
    suspend fun getByKb(kbId: String): List<KnowledgeDocumentEntity>

    @Query("SELECT * FROM knowledge_document WHERE id = :id")
    suspend fun getById(id: String): KnowledgeDocumentEntity?

    @Insert
    suspend fun insert(entity: KnowledgeDocumentEntity)

    @Insert
    suspend fun insertSource(parts: List<KnowledgeDocumentSourcePartEntity>)

    @Query("SELECT content FROM knowledge_document_source WHERE doc_id = :id ORDER BY part")
    suspend fun readSource(id: String): List<ByteArray>

    @Query("UPDATE knowledge_document SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String)

    @Query("UPDATE knowledge_document SET status = :status, fail_reason = :reason WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, reason: String = ""): Int

    @Query("DELETE FROM knowledge_document WHERE id = :id")
    suspend fun delete(id: String)
}
