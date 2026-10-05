package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.mine.minechat.core.database.entity.AssistantRegexScriptEntity
import com.mine.minechat.core.database.entity.AssistantWorldBookEntity

/**
 * 助手全局引用 DAO —— 两张连接表 `assistant_world_book` + `assistant_regex_script`（多对多，见方案.md §3.3）。
 *
 * 只承载「助手引用了哪些**全局**世界书 / 正则」；私有项靠各表的 owner_assistant_id 归属，不走此处。
 * 引用顺序由 [AssistantWorldBookEntity.sortOrder] / [AssistantRegexScriptEntity.sortOrder] 表达（组装时按此序合并）。
 * 连接行 FK 双级联：删助手 / 删被引用的全局项 → 连接行自动消失，不留悬空 id。
 */
@Dao
interface AssistantRefDao {
    // ---- 全局世界书引用 ----

    @Query("SELECT world_book_id FROM assistant_world_book WHERE assistant_id = :assistantId ORDER BY sort_order ASC")
    suspend fun getWorldBookIds(assistantId: String): List<String>

    @Query("DELETE FROM assistant_world_book WHERE assistant_id = :assistantId")
    suspend fun clearWorldBookRefs(assistantId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorldBookRefs(refs: List<AssistantWorldBookEntity>)

    // ---- 全局正则引用 ----

    @Query("SELECT script_id FROM assistant_regex_script WHERE assistant_id = :assistantId ORDER BY sort_order ASC")
    suspend fun getRegexScriptIds(assistantId: String): List<String>

    @Query("DELETE FROM assistant_regex_script WHERE assistant_id = :assistantId")
    suspend fun clearRegexScriptRefs(assistantId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRegexScriptRefs(refs: List<AssistantRegexScriptEntity>)

    // ---- 事务封装 ----

    /** 整组替换某助手引用的全局世界书（删旧引用 + 按列表序重插，sort_order = 下标）。 */
    @Transaction
    suspend fun replaceWorldBookRefs(assistantId: String, worldBookIds: List<String>) {
        clearWorldBookRefs(assistantId)
        if (worldBookIds.isNotEmpty()) {
            insertWorldBookRefs(
                worldBookIds.mapIndexed { i, id -> AssistantWorldBookEntity(assistantId, id, i) },
            )
        }
    }

    /** 整组替换某助手引用的全局正则（删旧引用 + 按列表序重插，sort_order = 下标）。 */
    @Transaction
    suspend fun replaceRegexScriptRefs(assistantId: String, scriptIds: List<String>) {
        clearRegexScriptRefs(assistantId)
        if (scriptIds.isNotEmpty()) {
            insertRegexScriptRefs(
                scriptIds.mapIndexed { i, id -> AssistantRegexScriptEntity(assistantId, id, i) },
            )
        }
    }
}
