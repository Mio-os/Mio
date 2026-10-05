package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.dao.WorldBookDao
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * 世界书仓库实现：头表 `world_books` + 明细 `world_book_entries`（聚合）。
 * 列表流只含头；[getById] / [getByIds] / [getPrivateForAssistant] 返回完整聚合。
 * [getByIds] 保持入参 id 顺序、缺失跳过（助手引用的全局书按引用序解析）。
 * [ensurePrivateBook] 落实助手级「单内置书」语义：有则取第一本，无则自动建（对齐 MR ensureWorldBook）。
 */
class WorldBookRepositoryImpl(
    private val worldBookDao: WorldBookDao,
    private val db: MineChatDatabase,
) : WorldBookRepository {

    override val globalWorldBooks: Flow<List<WorldBook>> =
        worldBookDao.observeGlobal().map { list -> list.map { it.toDomain() } }

    override suspend fun ensurePrivateBook(assistantId: String): String {
        worldBookDao.getByOwner(assistantId).firstOrNull()?.let { return it.id }
        val now = System.currentTimeMillis()
        val book = WorldBook(id = UUID.randomUUID().toString(), name = DEFAULT_PRIVATE_BOOK_NAME, ownerAssistantId = assistantId)
        worldBookDao.upsert(book.toEntity(createdAt = now, updatedAt = now))
        return book.id
    }

    override suspend fun getById(id: String): WorldBook? {
        val header = worldBookDao.getById(id) ?: return null
        return header.toDomain(worldBookDao.getEntries(id).map { it.toDomain() })
    }

    override suspend fun getByIds(ids: List<String>): List<WorldBook> {
        if (ids.isEmpty()) return emptyList()
        val byId = worldBookDao.getByIds(ids).associateBy { it.id }
        return ids.mapNotNull { id -> byId[id] }
            .map { header -> header.toDomain(worldBookDao.getEntries(header.id).map { it.toDomain() }) }
    }

    override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> =
        worldBookDao.getByOwner(assistantId)
            .map { header -> header.toDomain(worldBookDao.getEntries(header.id).map { it.toDomain() }) }

    override suspend fun upsert(worldBook: WorldBook) {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val existing = worldBookDao.getById(worldBook.id)
            val header = worldBook.toEntity(
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
            worldBookDao.replaceWorldBook(header, worldBook.entries.map { it.toEntity(worldBook.id) })
        }
    }

    override suspend fun delete(id: String) {
        worldBookDao.deleteById(id)
    }

    private companion object {
        /** 助手内置书默认名（对齐 MR ensureWorldBook 的「世界书」）。 */
        const val DEFAULT_PRIVATE_BOOK_NAME = "世界书"
    }
}
