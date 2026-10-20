package com.mine.minechat.core.memory.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mine.minechat.core.memory.entity.MemoryRunEntity
import kotlinx.coroutines.flow.Flow

/** 沉淀历史 DAO（scope 复合键查询；列表弹窗消费，倒序限量）。 */
@Dao
interface MemoryRunDao {

    @Insert
    suspend fun insert(entity: MemoryRunEntity)

    @Query("SELECT * FROM memory_runs WHERE scopeType = :scopeType AND scopeId = :scopeId ORDER BY finishedAt DESC LIMIT $LIMIT")
    fun runsByScope(scopeType: String, scopeId: String): Flow<List<MemoryRunEntity>>

    @Query("DELETE FROM memory_runs WHERE scopeType = :scopeType AND scopeId = :scopeId")
    suspend fun clearByScope(scopeType: String, scopeId: String)

    companion object {
        /** 历史列表上限（弹窗显示量级）。 */
        const val LIMIT = 50
    }
}
