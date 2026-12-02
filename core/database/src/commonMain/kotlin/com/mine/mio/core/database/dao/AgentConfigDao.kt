package com.mine.mio.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.mio.core.database.entity.AgentConfigEntity
import kotlinx.coroutines.flow.Flow

// 配置层表 DAO：唯一写入口 @Upsert；查询一律带 scope，防跨层串读。
@Dao
interface AgentConfigDao {

    @Query("SELECT * FROM agent_config WHERE scope = :scope AND owner_id = :ownerId LIMIT 1")
    suspend fun get(scope: String, ownerId: String): AgentConfigEntity?

    @Query("SELECT * FROM agent_config WHERE scope = :scope AND owner_id = :ownerId LIMIT 1")
    fun observe(scope: String, ownerId: String): Flow<AgentConfigEntity?>

    // 某层的全部行（列表页一次取齐，避免逐会话 N+1）。
    @Query("SELECT * FROM agent_config WHERE scope = :scope")
    suspend fun listByScope(scope: String): List<AgentConfigEntity>

    // 某层全部行的订阅（助手列表跟着配置热更新）。
    @Query("SELECT * FROM agent_config WHERE scope = :scope")
    fun observeByScope(scope: String): Flow<List<AgentConfigEntity>>

    @Query("""
        SELECT agent_config.* FROM agent_config JOIN session ON session.id = agent_config.owner_id
        WHERE scope = 'SESSION' AND owner_id IN (
            SELECT anchor_id FROM automation_tasks WHERE anchor_type = 'SESSION'
        )
    """)
    fun observeAutomationSessionConfigs(): Flow<List<AgentConfigEntity>>

    @Query("DELETE FROM agent_config WHERE scope = 'ASSISTANT' AND NOT EXISTS (SELECT 1 FROM assistant WHERE assistant.id = owner_id)")
    suspend fun deleteOrphanAssistants()

    @Query("DELETE FROM agent_config WHERE scope = 'SESSION' AND NOT EXISTS (SELECT 1 FROM session WHERE session.id = owner_id)")
    suspend fun deleteOrphanSessions()

    @Query("DELETE FROM agent_config WHERE scope = 'AUTOMATION' AND NOT EXISTS (SELECT 1 FROM automation_tasks WHERE automation_tasks.id = owner_id)")
    suspend fun deleteOrphanTasks()

    @Upsert
    suspend fun upsert(entity: AgentConfigEntity)

    @Query("DELETE FROM agent_config WHERE scope = :scope AND owner_id = :ownerId")
    suspend fun delete(scope: String, ownerId: String)

    // 批量删（删会话/删助手级联清配置行）。
    @Query("DELETE FROM agent_config WHERE scope = :scope AND owner_id IN (:ownerIds)")
    suspend fun deleteByIds(scope: String, ownerIds: List<String>)
}
