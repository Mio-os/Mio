package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.Flow

/**
 * 世界书仓库（仅定义接口，实现在 core/repository）。
 *
 * 头表 `world_books` + 明细 `world_book_entries`（见 design/功能/ST组装管线/方案.md §3.3）。
 * 归属：owner_assistant_id 为 null = 全局共享库（助手经连接表引用才生效，多本列表管理）；
 * 非 null = 该助手私有——**单内置书**（对齐 ST 一卡一书），入口经 [ensurePrivateBook]
 * 直达书详情，不再有私有书列表页。
 * 列表流只含头；明细随 [getById] / [getByIds] / [getPrivateForAssistant] 一次性返回完整聚合。
 */
interface WorldBookRepository {
    /** 全局共享库（owner 为 null；仅头列表，响应头表变化）。管理 UI 用。 */
    val globalWorldBooks: Flow<List<WorldBook>>

    /**
     * 取该助手的内置世界书 id：已有私有书返回第一本（创建序；遗留多本同此），
     * 没有则自动新建默认名「世界书」的空书。助手详情世界书入口用——点击即达，无则即建。
     */
    suspend fun ensurePrivateBook(assistantId: String): String

    /** 取单本书（头 + 全部明细）；不存在返回 null。 */
    suspend fun getById(id: String): WorldBook?

    /** 按 id 批量取全局书（完整聚合）：保持入参顺序、缺失 id 跳过。助手引用的全局书解析用。 */
    suspend fun getByIds(ids: List<String>): List<WorldBook>

    /** 某助手全部私有书（完整聚合，owner=assistantId）。组装用。 */
    suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook>

    /** 新增或全量更新：头 + 明细整组原子重建。 */
    suspend fun upsert(worldBook: WorldBook)

    /** 删书（FK 级联删其明细 + 指向它的助手引用连接行）。 */
    suspend fun delete(id: String)
}
