package com.mine.minechat.core.repository

import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.database.dao.SessionDao
import com.mine.minechat.core.database.entity.SessionEntity
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.RunIntervention
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

// 会话仓库实现：配置快照住 agent_config(scope=SESSION)，ChatSession.config 是投影；
// 列表整层一次取齐配置，不做逐会话 N+1
class SessionRepositoryImpl(
    private val sessionDao: SessionDao,
    private val configDao: AgentConfigDao,
    private val attachments: AttachmentRepository,
    // 事务边界：删会话 = 子树行 + config 行两件事，必须同生共死
    private val tx: TransactionRunner,
) : SessionRepository {

    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
        sessionDao.observeByAssistant(assistantId).map { rows -> rows.toDomainList() }

    override fun observeMainSessions(): Flow<List<ChatSession>> =
        sessionDao.observeAllMain().map { rows -> rows.toDomainList() }

    override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
        sessionDao.observeChildren(parentSessionId).map { rows -> rows.toDomainList() }

    // 沉淀会话列表（2026-11-09 面板分家）：parentSessionId 空 = 全局域（builtin_system 名下）
    override fun observeMemorySessions(parentSessionId: String?): Flow<List<ChatSession>> =
        if (parentSessionId == null) {
            sessionDao.observeGlobalMemorySessions().map { rows -> rows.toDomainList() }
        } else {
            sessionDao.observeMemoryChildren(parentSessionId).map { rows -> rows.toDomainList() }
        }

    override fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<ChatSession>> =
        sessionDao.observeMemorySessionsOfAssistant(assistantId).map { rows -> rows.toDomainList() }

    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> =
        sessionDao.idsByAssistant(assistantId)

    override suspend fun mainSessionIds(): List<String> =
        sessionDao.mainSessionIds()

    override suspend fun getById(id: String): ChatSession? = tx.run {
        sessionDao.getById(id)?.toDomain(configOf(id))
    }

    override fun observeById(id: String): Flow<ChatSession?> =
        combine(
            sessionDao.observeById(id),
            configDao.observe(ConfigScope.SESSION.name, id),
        ) { entity, configRow -> entity?.toDomain(configRow?.toSessionConfig()) }

    // 删除回退：最近一条有真实消息的会话（配置投影同 getById）
    override suspend fun latestWithMessages(assistantId: String): ChatSession? =
        sessionDao.latestWithMessages(assistantId)?.let { it.toDomain(configOf(it.id)) }

    override suspend fun upsert(session: ChatSession) {
        saveSession(session)
    }

    override suspend fun createSession(session: ChatSession, initialize: (SessionConfig) -> SessionConfig): ChatSession =
        saveSession(session, initialize = initialize)

    override suspend fun createWithBaseline(session: ChatSession, baseline: AgentConfigBaseline, origin: AgentConfigSource) {
        saveSession(session.copy(config = baseline.values, modelId = baseline.values.chatModelId.ifBlank { null }), baseline to origin)
    }

    private suspend fun saveSession(
        session: ChatSession,
        birth: Pair<AgentConfigBaseline, AgentConfigSource>? = null,
        initialize: ((SessionConfig) -> SessionConfig)? = null,
    ): ChatSession = tx.run {
        val existing = sessionDao.getById(session.id)
        val now = System.currentTimeMillis()
        check((birth == null && initialize == null) || existing == null) { "会话出生基线只能在创建时写入" }
        val row = configDao.get(ConfigScope.SESSION.name, session.id) ?: if (birth == null) {
            newSessionConfig(session, now)
        } else configRow(ConfigScope.SESSION, session.id).freeze(birth.first.copy(values = session.birthConfig(birth.first.values)), birth.second, now)
        val current = row.toSessionConfig()
        val requested = session.birthConfig(initialize?.invoke(current) ?: session.config ?: current)
        val entity = session.copy(config = requested).toEntity(existing?.createdAt ?: now, now)
        val model = when {
            initialize != null -> session.modelId ?: requested.chatModelId
            existing == null -> session.modelId ?: current.chatModelId
            else -> session.modelId.orEmpty()
        }
        val next = row.patch(current, requested.copy(chatModelId = model))
        val saved = if (existing != null && session.config == null) entity.copy(
            workspaceCwd = existing.workspaceCwd,
            workspaceBindingId = existing.workspaceBindingId,
        ) else entity
        sessionDao.upsert(saved)
        if (existing == null || next != row) configDao.upsert(next)
        saved.toDomain(next.toSessionConfig())
    }

    private suspend fun newSessionConfig(session: ChatSession, now: Long): com.mine.minechat.core.database.entity.AgentConfigEntity {
        val parent = session.parentSessionId?.let { configDao.get(ConfigScope.SESSION.name, it) }
        val base = parent?.frozenSession() ?: configDao.assistantBaseline(session.assistantId)
        val source = if (parent == null) AgentConfigSource(AgentConfigScope.ASSISTANT, session.assistantId)
            else AgentConfigSource(AgentConfigScope.SESSION, parent.ownerId)
        return configRow(ConfigScope.SESSION, session.id).freeze(base.copy(values = session.birthConfig(base.values)), source, now)
    }

    private fun ChatSession.birthConfig(config: SessionConfig): SessionConfig =
        if (sessionType == SessionType.MAIN) config else config.copy(runInterventions = emptyList())

    override fun observesLocalInterventions(sessionId: String): Flow<Boolean> =
        configDao.observe(ConfigScope.SESSION.name, sessionId).map { row ->
            row?.overrides()?.fields?.containsKey(SessionConfig::runInterventions.name) == true
        }

    override suspend fun setLocalInterventions(sessionId: String, value: List<RunIntervention>?) {
        tx.run {
            val row = requireNotNull(configDao.get(ConfigScope.SESSION.name, sessionId))
            val patched = row.patchField(SessionConfig::runInterventions.name, value?.let { row.toSessionConfig().copy(runInterventions = it) })
            if (patched != row) configDao.upsert(patched)
        }
    }

    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
        tx.run {
            val entity = sessionDao.getById(sessionId) ?: return@run
            val row = checkNotNull(configDao.get(ConfigScope.SESSION.name, sessionId))
            val current = entity.toDomain(row.toSessionConfig()).config
            val next = transform(current)
            if (next == current) return@run
            val patched = row.patch(checkNotNull(current), next)
            if (patched != row) configDao.upsert(patched)
            if (next.workspaceCwd != entity.workspaceCwd || next.workspaceBindingId != entity.workspaceBindingId) {
                sessionDao.upsert(entity.copy(workspaceCwd = next.workspaceCwd, workspaceBindingId = next.workspaceBindingId))
            }
        }
    }

    // 删会话（单条）：委托批量口
    override suspend fun delete(id: String) = delete(listOf(id))

    // 删会话（单/多选共用）：一个事务里删完整棵会话子树（WITH RECURSIVE）+ 各自的 config 行；
    // 消息树由外键级联带走，附件文件由差集清扫兜底
    override suspend fun delete(ids: List<String>) {
        if (ids.isEmpty()) return
        attachments.retainExistingImages()
        val deleted = tx.run {
            val subtree = ids.distinct()
                .flatMap { sessionDao.subtreeIds(it) }
                .distinct()
            if (subtree.isEmpty()) return@run emptyList()
            sessionDao.deleteByIds(subtree)
            configDao.deleteByIds(ConfigScope.SESSION.name, subtree)
            subtree
        }
        // 附件清扫是删除后的尽力而为：失败不影响「会话已删」的事实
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

    // 孤儿扫除：删掉出生锚悬空的子会话行；消息仓储删树后与启动对账两路触发
    override suspend fun sweepOrphanChildren() {
        tx.run {
            sessionDao.sweepOrphanChildren()
            configDao.deleteOrphanSessions()
        }
    }

    // TTL 扫除：过期派生会话（子代理/记忆沉淀）走既有删除口（子树/config/附件卫生同享）
    override suspend fun sweepDerivedSessions(cutoff: Long): Int {
        val ids = sessionDao.derivedIdsExpiredBefore(cutoff)
        if (ids.isEmpty()) return 0
        delete(ids)
        return ids.size
    }

    // 空行扫除：删掉零消息的 MAIN 会话行；宽限线防误伤刚建的行
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) {
        tx.run {
            sessionDao.sweepEmptySessions(keep.toList(), System.currentTimeMillis() - graceMs)
            configDao.deleteOrphanSessions()
        }
    }

    // 单会话配置投影（无行 = null = 未落库态哨兵）
    private suspend fun configOf(sessionId: String): SessionConfig? =
        configDao.get(ConfigScope.SESSION.name, sessionId)?.toSessionConfig()

    // 列表投影：配置层一次取齐再按 ownerId 配
    private suspend fun List<SessionEntity>.toDomainList(): List<ChatSession> {
        if (isEmpty()) return emptyList()
        val configs = configDao.listByScope(ConfigScope.SESSION.name).associate { it.ownerId to it.toSessionConfig() }
        return map { it.toDomain(configs[it.id]) }
    }
}
