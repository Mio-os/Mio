package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.RegexScriptEntity
import kotlinx.coroutines.flow.Flow

/**
 * 正则脚本 DAO —— 单表 `regex_scripts`（三来源同表，用列区分，见方案.md §3.5）。
 *  - 全局库：owner_assistant_id IS NULL AND preset_id IS NULL；
 *  - 助手私有：owner_assistant_id = assistantId；
 *  - 预设内置：preset_id = presetId。
 * 助手对全局脚本的引用走连接表（见 [AssistantRefDao]）。
 */
@Dao
interface RegexScriptDao {
    /** 全局正则库（无 owner、无 preset）。 */
    @Query("SELECT * FROM regex_scripts WHERE owner_assistant_id IS NULL AND preset_id IS NULL ORDER BY created_at ASC")
    fun observeGlobal(): Flow<List<RegexScriptEntity>>

    /** 某助手的私有正则（owner = assistantId，scope=SCOPED）。 */
    @Query("SELECT * FROM regex_scripts WHERE owner_assistant_id = :assistantId ORDER BY created_at ASC")
    fun observeByOwner(assistantId: String): Flow<List<RegexScriptEntity>>

    /** 某助手的私有正则（一次性，组装取全量用；区别于 [observeByOwner] 的响应式流）。 */
    @Query("SELECT * FROM regex_scripts WHERE owner_assistant_id = :assistantId ORDER BY created_at ASC")
    suspend fun getByOwner(assistantId: String): List<RegexScriptEntity>

    /** 某预设的内置正则（preset_id = presetId，scope=PRESET，响应式流；预设级管理 UI 用）。 */
    @Query("SELECT * FROM regex_scripts WHERE preset_id = :presetId ORDER BY created_at ASC")
    fun observeByPreset(presetId: String): Flow<List<RegexScriptEntity>>

    /** 某预设的内置正则（一次性，组装取全量用；区别于 [observeByPreset] 的响应式流）。 */
    @Query("SELECT * FROM regex_scripts WHERE preset_id = :presetId ORDER BY created_at ASC")
    suspend fun getByPreset(presetId: String): List<RegexScriptEntity>

    /** 某全局正则组的脚本（group_id = groupId，组详情页用）。 */
    @Query("SELECT * FROM regex_scripts WHERE group_id = :groupId ORDER BY created_at ASC")
    fun observeByGroup(groupId: String): Flow<List<RegexScriptEntity>>

    /** 删组级联：清掉组内全部脚本（仓库层与删组行同事务，group_id 无 FK 靠这里保证同生共死）。 */
    @Query("DELETE FROM regex_scripts WHERE group_id = :groupId")
    suspend fun deleteByGroupId(groupId: String)

    @Query("SELECT * FROM regex_scripts WHERE id = :id")
    suspend fun getById(id: String): RegexScriptEntity?

    /** 按 id 批量取（助手引用的全局正则：referencedRegexScriptIds → 实体）。 */
    @Query("SELECT * FROM regex_scripts WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<RegexScriptEntity>

    @Upsert
    suspend fun upsert(script: RegexScriptEntity)

    @Query("DELETE FROM regex_scripts WHERE id = :id")
    suspend fun deleteById(id: String)
}
