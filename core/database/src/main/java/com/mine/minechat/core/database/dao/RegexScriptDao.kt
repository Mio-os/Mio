package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.RegexScriptEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RegexScriptDao {
    @Query("SELECT * FROM regex_scripts WHERE preset_id = :id ORDER BY sort_order, id")
    fun observeByPreset(id: String): Flow<List<RegexScriptEntity>>

    @Query("SELECT * FROM regex_scripts WHERE preset_id = :id ORDER BY sort_order, id")
    suspend fun getByPreset(id: String): List<RegexScriptEntity>

    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM regex_scripts WHERE preset_id = :id")
    suspend fun nextPresetOrder(id: String): Int

    @Query("SELECT s.* FROM regex_scripts s JOIN regex_groups g ON s.group_id = g.id WHERE g.owner_assistant_id IS NULL ORDER BY s.group_id, s.sort_order, s.id")
    fun observeGlobal(): Flow<List<RegexScriptEntity>>

    @Query("SELECT s.* FROM regex_scripts s JOIN regex_groups g ON s.group_id = g.id WHERE g.owner_assistant_id = :assistantId ORDER BY s.sort_order, s.id")
    fun observeByOwner(assistantId: String): Flow<List<RegexScriptEntity>>

    @Query("SELECT s.* FROM regex_scripts s JOIN regex_groups g ON s.group_id = g.id WHERE g.owner_assistant_id = :assistantId ORDER BY s.sort_order, s.id")
    suspend fun getByOwner(assistantId: String): List<RegexScriptEntity>

    @Query("SELECT * FROM regex_scripts WHERE group_id = :groupId ORDER BY sort_order, id")
    fun observeByGroup(groupId: String): Flow<List<RegexScriptEntity>>

    @Query("""
        SELECT s.* FROM regex_scripts s JOIN regex_groups g ON s.group_id = g.id
        WHERE s.group_id IN (:ids) AND (g.owner_assistant_id IS NULL OR g.owner_assistant_id = :assistantId)
        ORDER BY s.sort_order, s.id
    """)
    suspend fun getByGroups(ids: List<String>, assistantId: String?): List<RegexScriptEntity>

    @Query("""
        SELECT s.* FROM regex_scripts s JOIN regex_groups g ON s.group_id = g.id
        WHERE s.group_id IN (:ids) AND (g.owner_assistant_id IS NULL OR g.owner_assistant_id = :assistantId)
        ORDER BY s.sort_order, s.id
    """)
    fun observeByGroups(ids: List<String>, assistantId: String?): Flow<List<RegexScriptEntity>>

    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM regex_scripts WHERE group_id = :groupId")
    suspend fun nextOrder(groupId: String): Int

    @Query("SELECT * FROM regex_scripts WHERE id = :id")
    suspend fun getById(id: String): RegexScriptEntity?

    // 按 id 批量取（助手引用的全局正则 → 实体）。
    @Query("SELECT * FROM regex_scripts WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<RegexScriptEntity>

    @Upsert
    suspend fun upsert(script: RegexScriptEntity)

    @Query("DELETE FROM regex_scripts WHERE id = :id")
    suspend fun deleteById(id: String)
}
