package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.WorldBookEntity
import com.mine.minechat.core.database.entity.WorldBookEntryEntity
import kotlinx.coroutines.flow.Flow

/**
 * 世界书 DAO —— 头表 `world_books` + 明细表 `world_book_entries`（聚合）。
 * 归属：`owner_assistant_id IS NULL` = 全局共享库；非 NULL = 该助手私有（随助手生灭）。
 * 明细 FK 级联：删书连带删条目；[replaceWorldBook] 事务内重建明细。
 */
@Dao
interface WorldBookDao {
    /** 全局共享库（owner IS NULL），列表只含头、不含明细。 */
    @Query("SELECT * FROM world_books WHERE owner_assistant_id IS NULL ORDER BY created_at ASC")
    fun observeGlobal(): Flow<List<WorldBookEntity>>

    /** 某助手的私有世界书（一次性；创建序——组装取全量 / 单内置书 ensurePrivateBook 取第一本用）。 */
    @Query("SELECT * FROM world_books WHERE owner_assistant_id = :assistantId ORDER BY created_at ASC")
    suspend fun getByOwner(assistantId: String): List<WorldBookEntity>

    @Query("SELECT * FROM world_books WHERE id = :id")
    suspend fun getById(id: String): WorldBookEntity?

    /** 按 id 批量取（助手引用的全局书：referencedWorldBookIds → 实体）。 */
    @Query("SELECT * FROM world_books WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<WorldBookEntity>

    @Query("SELECT * FROM world_book_entries WHERE world_book_id = :worldBookId")
    suspend fun getEntries(worldBookId: String): List<WorldBookEntryEntity>

    @Upsert
    suspend fun upsert(worldBook: WorldBookEntity)

    @Upsert
    suspend fun upsertEntries(entries: List<WorldBookEntryEntity>)

    @Query("DELETE FROM world_book_entries WHERE world_book_id = :worldBookId")
    suspend fun deleteEntries(worldBookId: String)

    @Query("DELETE FROM world_books WHERE id = :id")
    suspend fun deleteById(id: String)

    /** 原子替换：upsert 头 + 删旧明细 + 插新明细。 */
    @Transaction
    suspend fun replaceWorldBook(worldBook: WorldBookEntity, entries: List<WorldBookEntryEntity>) {
        upsert(worldBook)
        deleteEntries(worldBook.id)
        upsertEntries(entries)
    }
}
