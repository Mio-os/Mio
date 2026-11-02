package com.mine.minechat.core.knowledge.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.knowledge.entity.KnowledgeBaseEntity
import kotlinx.coroutines.flow.Flow

/** 知识库 DAO：库 CRUD（删库级联删 documents+chunks 由 FK CASCADE 承担）。 */
@Dao
interface KnowledgeBaseDao {

    // 创建顺序（旧在上、新建排下面——用户裁定 2026-11-02，与其他实体列表统一口径）
    @Query("SELECT * FROM knowledge_base ORDER BY created_at ASC")
    fun observeAll(): Flow<List<KnowledgeBaseEntity>>

    @Query("SELECT * FROM knowledge_base WHERE id = :id")
    suspend fun getById(id: String): KnowledgeBaseEntity?

    @Upsert
    suspend fun upsert(entity: KnowledgeBaseEntity)

    @Query("DELETE FROM knowledge_base WHERE id = :id")
    suspend fun delete(id: String)
}
