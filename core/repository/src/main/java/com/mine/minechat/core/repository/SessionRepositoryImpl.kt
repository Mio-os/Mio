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
 * 会话仓库实现。**配置快照自（v41）起住 `config_snapshot` 表**（`scope = SESSION`）：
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
    /** 事务边界：删会话 = 子树行 + config 行两件事，必须同生共死（`TransactionRunner` 同 MessageRepositoryImpl 先例）。 */
    private val tx: TransactionRunner,
) : SessionRepository {

    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
        sessionDao.observeByAssistant(assistantId).map { rows -> rows.toDomainList() }

    override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
        sessionDao.observeChildren(parentSessionId).map { rows -> rows.toDomainList() }

    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> =
        sessionDao.idsByAssistant(assistantId)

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
     * **同值即跳过落库**：transform 原样返回（滑条高频同值回调的常态）= 无变化 ⇒
     * 不写行、不刷 `updatedAt`（会话列表排序不该被空操作刷新）、不触发 Flow 重发。
     * ⚠ 判据只能比本次传入的 config：调用方要判「值没变」必须用 transform 里的 `c`，
     * 不得拿助手出厂值当对照。
     */
    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
        val existing = sessionDao.getById(sessionId)?.toDomain(configOf(sessionId)) ?: return
        val next = transform(existing.config)
        if (next == existing.config) return
        configDao.upsert(next.toConfigRow(ConfigScope.SESSION, sessionId))
    }

    /**
     * 删会话（单条）：委托批量口，语义完全一致。
     *
     * @see delete
     */
    override suspend fun delete(id: String) = delete(listOf(id))

    /**
     * 删会话（单/多选共用）：**一个事务**里删完整棵会话子树 + 各自的 config 行。
     *
     * 子树 = 根 + 全部后代（`WITH RECURSIVE`）：`parent_session_id` 是软引用，没有 FK 可级联，
     * 只删根会留下不可见的子代理/孙代会话与它们的消息。消息树由 `message.session_id` 的外键
     * 递归级联带走，不需要逐条删。附件文件仍由差集清扫兜底（年龄闸门见 [AttachmentRepository]）。
     */
    override suspend fun delete(ids: List<String>) {
        if (ids.isEmpty()) return
        val deleted = tx.run {
            val subtree = ids.distinct()
                .flatMap { sessionDao.subtreeIds(it) }
                .distinct()
            if (subtree.isEmpty()) return@run emptyList()
            sessionDao.deleteByIds(subtree)
            configDao.deleteByIds(ConfigScope.SESSION.name, subtree)
            subtree
        }
        // 附件清扫是**删除后的尽力而为**：失败不能让「会话已删」这个事实回滚/报告失败
        // （下一次启动还会再扫一次；差集判据本身可重入）。
        if (deleted.isNotEmpty()) runCatching { attachments.sweepOrphans() }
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

    /** P9 空行扫除：零消息的 MAIN 会话行删除（急建被放弃的尸体）；宽限线防误伤刚建的行。 */
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) {
        sessionDao.sweepEmptySessions(keep.toList(), System.currentTimeMillis() - graceMs)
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
