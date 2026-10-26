package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.ConfigSnapshotDao
import com.mine.minechat.core.database.dao.SessionDao
import com.mine.minechat.core.database.entity.SessionEntity
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * 会话仓库实现。**配置快照自 2026-10-26（v41）起住 `config_snapshot` 表**（`scope = SESSION`）：
 * `session` 表只剩身份/结构列，领域侧 [ChatSession.config] 是**投影**——读会话时由本类从配置表填回，
 * 故所有既有调用方（`session.config ?: SessionConfig.of(assistant)` 那一串）零改动。
 *
 * 读口径：
 *  - [getById] / [observeById]：单会话，会话行 + 配置行各一次（observe 走 combine，读-改-写一跳的写侧不变）；
 *  - 列表（[observeByAssistant] / [observeChildren]）：**整层一次取齐**再按 ownerId 配（不做逐会话 N+1）。
 */
class SessionRepositoryImpl(
    private val sessionDao: SessionDao,
    private val configDao: ConfigSnapshotDao,
    private val attachments: AttachmentRepository,
) : SessionRepository {

    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
        sessionDao.observeByAssistant(assistantId).map { rows -> rows.toDomainList() }

    override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
        sessionDao.observeChildren(parentSessionId).map { rows -> rows.toDomainList() }

    override suspend fun getById(id: String): ChatSession? =
        sessionDao.getById(id)?.toDomain(configOf(id))

    override fun observeById(id: String): Flow<ChatSession?> =
        combine(
            sessionDao.observeById(id),
            configDao.observe(ConfigScope.SESSION.name, id),
        ) { entity, configRow -> entity?.toDomain(configRow?.toSessionConfig()) }

    override suspend fun upsert(session: ChatSession) {
        // 更新时保留创建时间，只刷新更新时间
        val existing = sessionDao.getById(session.id)
        val now = System.currentTimeMillis()
        sessionDao.upsert(
            session.toEntity(
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
        )
        // 配置行：只在「确实带着快照」且「与库里的不同」时写（模型/标题这类行内改动不重复写配置）
        session.config?.let { cfg ->
            val current = configDao.get(ConfigScope.SESSION.name, session.id)?.payload
            if (current != cfg.toColumnString()) {
                configDao.upsert(cfg.toConfigRow(ConfigScope.SESSION, session.id, now))
            }
        }
    }

    /**
     * #47 分流写的会话侧唯一写口：读-改-写一跳（transform 内自决哨兵回退），不存在即跳过。
     * **同值即跳过落库**（2026-10-26）：transform 原样返回（滑条高频同值回调的常态）= 无变化 ⇒
     * 不写行、不刷 `updatedAt`（会话列表排序不该被空操作刷新）、不触发 Flow 重发。
     * ⚠ 判据只能比本次传入的 config：调用方要判「值没变」必须用 transform 里的 `c`，
     * 不得拿助手出厂值当对照（2026-10-26：曾因此让「助手当前值」在会话里永远写不进去）。
     */
    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
        val existing = sessionDao.getById(sessionId)?.toDomain(configOf(sessionId)) ?: return
        val next = transform(existing.config)
        if (next == existing.config) return
        configDao.upsert(next.toConfigRow(ConfigScope.SESSION, sessionId))
    }

    override suspend fun delete(id: String) {
        // 真会话化：删父会话级联删其子代理会话（消息随各自 FK 级联消失）
        val children = sessionDao.childIds(id)
        if (children.isNotEmpty()) sessionDao.deleteByIds(children)
        sessionDao.deleteById(id)
        configDao.deleteByIds(ConfigScope.SESSION.name, children + id)
        // 整会话消息行随 FK 级联消失，其附件文件不随之消失（性能债务 #7）→ 差集清扫兜底
        attachments.sweepOrphans()
    }

    override suspend fun delete(ids: List<String>) {
        if (ids.isEmpty()) return
        sessionDao.deleteByIds(ids)
        configDao.deleteByIds(ConfigScope.SESSION.name, ids)
        attachments.sweepOrphans()
    }

    override suspend fun setPinned(id: String, pinned: Boolean) {
        sessionDao.setPinned(listOf(id), pinned)
    }

    override suspend fun setPinned(ids: List<String>, pinned: Boolean) {
        sessionDao.setPinned(ids, pinned)
    }

    override suspend fun rename(id: String, title: String) {
        sessionDao.rename(id, title)
    }

    override suspend fun touch(id: String) {
        sessionDao.touch(id, System.currentTimeMillis())
    }

    /** 孤儿扫除（v36）：锚悬空的子会话行删除；消息仓储删树后与启动对账两路触发。 */
    override suspend fun sweepOrphanChildren() {
        sessionDao.sweepOrphanChildren()
    }

    /** 单会话配置投影（无行 = null = 新聊天未落库态哨兵）。 */
    private suspend fun configOf(sessionId: String): SessionConfig? =
        configDao.get(ConfigScope.SESSION.name, sessionId)?.toSessionConfig()

    /** 列表投影：配置层**一次取齐**再按 ownerId 配（N 条会话仍是一跳）。 */
    private suspend fun List<SessionEntity>.toDomainList(): List<ChatSession> {
        if (isEmpty()) return emptyList()
        val configs = configDao.listByScope(ConfigScope.SESSION.name).associate { it.ownerId to it.toSessionConfig() }
        return map { it.toDomain(configs[it.id]) }
    }
}
