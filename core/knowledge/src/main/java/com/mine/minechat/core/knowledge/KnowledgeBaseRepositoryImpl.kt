package com.mine.minechat.core.knowledge

import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.knowledge.dao.KnowledgeBaseDao
import com.mine.minechat.core.knowledge.search.ann.AnnIndexStore
import com.mine.minechat.core.model.KnowledgeBase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 知识库仓库实现：knowledge.db 桶内 knowledge_base 表（删库级联删由 FK CASCADE 承担）。
internal class KnowledgeBaseRepositoryImpl(
    private val kbDao: KnowledgeBaseDao,
    private val ann: AnnIndexStore,
) : KnowledgeBaseRepository {

    override val knowledgeBases: Flow<List<KnowledgeBase>> =
        kbDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun getById(id: String): KnowledgeBase? = kbDao.getById(id)?.toDomain()

    override suspend fun upsert(knowledgeBase: KnowledgeBase) = kbDao.upsert(knowledgeBase.toEntity())

    override suspend fun delete(id: String) = ann.mutate(id) { kbDao.delete(id) }
}
