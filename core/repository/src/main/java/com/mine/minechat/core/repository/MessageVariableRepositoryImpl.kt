package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageVariableDao
import com.mine.minechat.core.domain.repository.MessageVariableRepository
import com.mine.minechat.core.model.MessageVariable

/**
 * [MessageVariableRepository] 的 Room 实现。
 *
 * 形态刻意最薄：变量是「生成结束后才由解析引擎算出来」的**纯数据**，本层不承担任何 MVU 语义
 * （解析在 `core:domain/variable/`，是纯函数）；也**不吃** [RoomTransactionRunner] —— 全部访问都是
 * 单行 `@Upsert` / 单条查询，无跨表原子性需求（对比 [MessageRepositoryImpl] 的「删+插+改挂」三连）。
 */
class MessageVariableRepositoryImpl(private val dao: MessageVariableDao) : MessageVariableRepository {

    override suspend fun ofMessage(messageId: String): MessageVariable? =
        dao.getByMessage(messageId)?.toDomain()

    override suspend fun nearestWithData(messageId: String): MessageVariable? =
        dao.findNearestWithData(messageId)?.toDomain()

    override suspend fun bySession(sessionId: String): List<MessageVariable> =
        dao.getBySession(sessionId).map { it.toDomain() }

    override suspend fun upsert(variable: MessageVariable) = dao.upsert(variable.toEntity())
}