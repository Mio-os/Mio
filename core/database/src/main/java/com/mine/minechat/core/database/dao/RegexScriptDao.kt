package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.RegexScriptEntity
import kotlinx.coroutines.flow.Flow

// 正则脚本 DAO：单表三来源（全局库 / 助手私有 owner / 预设内置 preset_id）；助手对全局脚本的引用走连接表。
@Dao
interface RegexScriptDao {
    // 全局正则库（无 owner、无 preset）。
    @Query("SELECT * FROM regex_scripts WHERE owner_assistant_id IS NULL AND preset_id IS NULL ORDER BY created_at ASC")
    fun observeGlobal(): Flow<List<RegexScriptEntity>>

    // 某助手的私有正则（响应式流）。
    @Query("SELECT * FROM regex_scripts WHERE owner_assistant_id = :assistantId ORDER BY created_at ASC")
    fun observeByOwner(assistantId: String): Flow<List<RegexScriptEntity>>

    // 某助手的私有正则（一次性，组装取全量用）。
    @Query("SELECT * FROM regex_scripts WHERE owner_assistant_id = :assistantId ORDER BY created_at ASC")
    suspend fun getByOwner(assistantId: String): List<RegexScriptEntity>

    // 某预设的内置正则（响应式流，预设级管理 UI 用）。
    @Query("SELECT * FROM regex_scripts WHERE preset_id = :presetId ORDER BY created_at ASC")
    fun observeByPreset(presetId: String): Flow<List<RegexScriptEntity>>

    // 某预设的内置正则（一次性，组装取全量用）。
    @Query("SELECT * FROM regex_scripts WHERE preset_id = :presetId ORDER BY created_at ASC")
    suspend fun getByPreset(presetId: String): List<RegexScriptEntity>

    // 某全局正则组的脚本（组详情页用）。
    @Query("SELECT * FROM regex_scripts WHERE group_id = :groupId ORDER BY created_at ASC")
    fun observeByGroup(groupId: String): Flow<List<RegexScriptEntity>>

    // 删组级联：清掉组内全部脚本（group_id 无 FK，由仓库层与删组行同事务保证）。
    @Query("DELETE FROM regex_scripts WHERE group_id = :groupId")
    suspend fun deleteByGroupId(groupId: String)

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
