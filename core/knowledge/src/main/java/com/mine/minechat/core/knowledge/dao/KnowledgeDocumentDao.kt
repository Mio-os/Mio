package com.mine.minechat.core.knowledge.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.knowledge.entity.KnowledgeDocumentEntity
import kotlinx.coroutines.flow.Flow

/** 知识库文档 DAO：某库文档清单（UI 观察流）+ 单文档读写（导入/重试管线用）。 */
@Dao
interface KnowledgeDocumentDao {

    // 创建顺序（旧在上、新建排下面——用户裁定 2026-11-02，与 getByKb 内部口径统一）
    @Query("SELECT * FROM knowledge_document WHERE kb_id = :kbId ORDER BY created_at ASC")
    fun observeByKb(kbId: String): Flow<List<KnowledgeDocumentEntity>>

    @Query("SELECT * FROM knowledge_document WHERE kb_id = :kbId ORDER BY created_at")
    suspend fun getByKb(kbId: String): List<KnowledgeDocumentEntity>

    @Query("SELECT * FROM knowledge_document WHERE id = :id")
    suspend fun getById(id: String): KnowledgeDocumentEntity?

    @Upsert
    suspend fun upsert(entity: KnowledgeDocumentEntity)

    @Query("DELETE FROM knowledge_document WHERE id = :id")
    suspend fun delete(id: String)
}
