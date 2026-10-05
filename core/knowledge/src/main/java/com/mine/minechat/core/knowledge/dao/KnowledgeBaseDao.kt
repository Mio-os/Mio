package com.mine.minechat.core.knowledge.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.knowledge.entity.KnowledgeBaseEntity
import kotlinx.coroutines.flow.Flow

/** 知识库 DAO：库 CRUD（删库级联删 documents+chunks 由 FK CASCADE 承担）。 */
@Dao
interface KnowledgeBaseDao {

    @Query("SELECT * FROM knowledge_base ORDER BY created_at DESC")
    fun observeAll(): Flow<List<KnowledgeBaseEntity>>

    @Query("SELECT * FROM knowledge_base WHERE id = :id")
    suspend fun getById(id: String): KnowledgeBaseEntity?

    @Upsert
    suspend fun upsert(entity: KnowledgeBaseEntity)

    @Query("DELETE FROM knowledge_base WHERE id = :id")
    suspend fun delete(id: String)
}
