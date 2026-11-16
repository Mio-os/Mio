package com.mine.minechat.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.RegexGroupEntity
import kotlinx.coroutines.flow.Flow

// 组内脚本数投影（observeGroupCounts 用）。
data class GroupScriptCount(
    @ColumnInfo(name = "group_id") val groupId: String,
    @ColumnInfo(name = "script_count") val scriptCount: Int,
)

// 全局正则组 DAO：组列表与脚本数两条流在仓库层 combine 成带计数的列表。
@Dao
interface RegexGroupDao {
    @Query("SELECT * FROM regex_groups ORDER BY created_at ASC")
    fun observeAll(): Flow<List<RegexGroupEntity>>

    // 各组脚本数（GROUP BY 聚合流，脚本增删自动回流）。
    @Query(
        "SELECT group_id, COUNT(*) AS script_count FROM regex_scripts " +
            "WHERE group_id IS NOT NULL GROUP BY group_id"
    )
    fun observeGroupCounts(): Flow<List<GroupScriptCount>>

    @Query("SELECT COUNT(*) FROM regex_scripts WHERE group_id = :groupId")
    suspend fun countScripts(groupId: String): Int

    @Query("SELECT * FROM regex_groups WHERE id = :id")
    suspend fun getById(id: String): RegexGroupEntity?

    @Query("SELECT * FROM regex_groups WHERE owner_assistant_id = :assistantId")
    suspend fun getByOwner(assistantId: String): RegexGroupEntity?

    @Upsert
    suspend fun upsert(group: RegexGroupEntity)

    @Query("DELETE FROM regex_groups WHERE id = :id")
    suspend fun deleteById(id: String)
}
