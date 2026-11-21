package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.Flow

// 世界书仓库（实现在 core/repository）：全局共享库 + 助手私有内置书，聚合含全部明细
interface WorldBookRepository {
    // 全局共享库（owner 为 null；仅头列表）。管理 UI 用
    val globalWorldBooks: Flow<List<WorldBook>>

    fun observePrivateForAssistant(assistantId: String): Flow<List<WorldBook>> =
        kotlinx.coroutines.flow.flow { emit(getPrivateForAssistant(assistantId)) }

    // 取该助手的内置世界书 id：没有则自动新建空书。助手详情世界书入口用
    suspend fun ensurePrivateBook(assistantId: String): String

    // 取单本书（头 + 全部明细）；不存在返回 null
    suspend fun getById(id: String): WorldBook?

    // 按 id 批量取全局书（完整聚合）：保持入参顺序、缺失 id 跳过
    suspend fun getByIds(ids: List<String>): List<WorldBook>

    // 某助手全部私有书（完整聚合）。组装用
    suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook>

    // 新增或全量更新：头 + 明细整组原子重建
    suspend fun upsert(worldBook: WorldBook)

    // 删书（FK 级联删其明细 + 指向它的助手引用连接行）
    suspend fun delete(id: String)
}
