package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigSource
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ConfigScope
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

// 会话仓库实现：三层配置（GLOBAL → WORKSPACE 稀疏默认 → SESSION 创建即独立物化快照 Copy-on-Create）；
// 历史稀疏会话行仍按 GLOBAL 兼容兜底，自动化派发等冻结基线走 baselineJson；重置会话拷贝所属工作区当前默认并保留 workspaceId/cwd。
class SessionRepositoryImpl(
    private val sessionDao: SessionDao,
    private val configDao: AgentConfigDao,
    private val attachments: AttachmentRepository,
    // 事务边界：删会话 = 子树行 + config 行两件事，必须同生共死
    private val tx: TransactionRunner,
    private val usageRecorder: UsageLedgerRecorder? = null,
) : SessionRepository {

    private val globalFlow: Flow<AgentConfigBaseline>
        get() = configDao.observe(ConfigScope.GLOBAL.name, "").map { it.globalConfig() }

    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
        combine(
            sessionDao.observeByAssistant(assistantId),
            configDao.observeByScope(ConfigScope.SESSION.name),
            globalFlow,
        ) { rows, configs, global -> rows.toDomainList(configs, global) }

    override fun observeMainSessions(): Flow<List<ChatSession>> =
        combine(
            sessionDao.observeAllMain(),
            configDao.observeByScope(ConfigScope.SESSION.name),
            globalFlow,
        ) { rows, configs, global -> rows.toDomainList(configs, global) }

    override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
        combine(
            sessionDao.observeChildren(parentSessionId),
            configDao.observeByScope(ConfigScope.SESSION.name),
            globalFlow,
        ) { rows, configs, global -> rows.toDomainList(configs, global) }

    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> =
        sessionDao.idsByAssistant(assistantId)

    override suspend fun mainSessionIds(): List<String> =
        sessionDao.mainSessionIds()

    override suspend fun getById(id: String): ChatSession? = tx.run {
        val global = readGlobal()
        sessionDao.getById(id)?.withConfig(configOf(id), global)
    }

    override fun observeById(id: String): Flow<ChatSession?> =
        combine(
            sessionDao.observeById(id),
            configDao.observe(ConfigScope.SESSION.name, id),
            globalFlow,
        ) { entity, configRow, global -> entity?.withConfig(configRow, global) }

    // 删除回退：最近一条有真实消息的会话（配置投影同 getById）
    override suspend fun latestWithMessages(assistantId: String): ChatSession? = tx.run {
        val global = readGlobal()
        sessionDao.latestWithMessages(assistantId)?.let { it.withConfig(configOf(it.id), global) }
    }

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
    ): ChatSession {
        var createdNow: Long? = null
        val savedSession = tx.run {
            val existing = sessionDao.getById(session.id)
            val now = System.currentTimeMillis()
            if (existing == null) createdNow = now
            check((birth == null && initialize == null) || existing == null) { "会话出生基线只能在创建时写入" }
            val global = readGlobal()
            val existingRow = configDao.get(ConfigScope.SESSION.name, session.id)
            val row = existingRow ?: if (birth == null) {
                newSessionConfig(session, now)
            } else {
                configRow(ConfigScope.SESSION, session.id).freeze(birth.first, birth.second, now)
            }
            val parentValues = if (row.baselineJson != null) row.frozenSession().values else global.values
            val current = row.resolveSession(global).values
            val requested = initialize?.invoke(current) ?: session.config ?: current
            val entity = session.copy(config = requested).toEntity(existing?.createdAt ?: now, now)
            val model = when {
                initialize != null -> session.modelId ?: requested.chatModelId
                existing == null -> session.modelId ?: requested.chatModelId
                else -> session.modelId.orEmpty()
            }
            val finalized = requested.copy(chatModelId = model)
            // Copy-on-Create 独立物化快照：新建会话直接写满全量 Class A 字段，绝不因与 GLOBAL 同值而删键导致日后被全局改动倒灌污染
            val next = if (row.baselineJson != null) {
                row.patchAgainst(parentValues, current, finalized)
            } else {
                row.withMaterializedSnapshot(finalized, now)
            }
            val saved = if (existing != null && session.config == null) entity.copy(
                workspaceCwd = existing.workspaceCwd,
                workspaceBindingId = existing.workspaceBindingId,
            ) else entity
            val stored = existing?.let { saved.copy(sessionType = it.sessionType) } ?: saved
            sessionDao.upsert(stored)
            if (existingRow == null || next != row) configDao.upsert(next)
            stored.withConfig(next, global)
        }
        createdNow?.let { usageRecorder?.recordSessionCreated(it) }
        return savedSession
    }

    private suspend fun newSessionConfig(session: ChatSession, now: Long): AgentConfigEntity {
        val parent = session.parentSessionId?.let { configDao.get(ConfigScope.SESSION.name, it) }
        return parent?.copy(ownerId = session.id, updatedAt = now)
            ?: configRow(ConfigScope.SESSION, session.id).copy(updatedAt = now)
    }

    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
        tx.run {
            val entity = sessionDao.getById(sessionId) ?: return@run
            val global = readGlobal()
            val existingRow = configDao.get(ConfigScope.SESSION.name, sessionId)
            val row = existingRow ?: configRow(ConfigScope.SESSION, sessionId)
            val parentValues = if (row.baselineJson != null) row.frozenSession().values else global.values
            val current = entity.toDomain(row.resolveSession(global).values).config
            val next = transform(current)
            if (next == current) return@run
            val now = System.currentTimeMillis()
            val patched = if (row.baselineJson != null) {
                row.patchAgainst(parentValues, checkNotNull(current), next)
            } else {
                row.withMaterializedSnapshot(next, now)
            }
            if (existingRow == null || patched != row) configDao.upsert(patched)
            if (next.workspaceCwd != entity.workspaceCwd || next.workspaceBindingId != entity.workspaceBindingId) {
                sessionDao.upsert(entity.copy(workspaceCwd = next.workspaceCwd, workspaceBindingId = next.workspaceBindingId))
            }
        }
    }

    override suspend fun resetConfigToGlobal(sessionId: String) {
        tx.run {
            val entity = sessionDao.getById(sessionId) ?: return@run
            val global = readGlobal()
            val existingRow = configDao.get(ConfigScope.SESSION.name, sessionId)
            val preservedWs = existingRow?.resolveSession(global)?.values?.workspaceId
                ?.takeIf { it.isNotBlank() } ?: "default"
            val wsRow = configDao.get(ConfigScope.WORKSPACE.name, preservedWs)
            val baseTarget = wsRow.workspaceConfig(global, preservedWs).effective
            val nextCwd = baseTarget.workspaceCwd.ifBlank { entity.workspaceCwd }
            val nextBinding = baseTarget.workspaceBindingId.ifBlank { entity.workspaceBindingId }
            val materialized = baseTarget.copy(workspaceCwd = nextCwd, workspaceBindingId = nextBinding)
            val now = System.currentTimeMillis()
            configDao.upsert(configRow(ConfigScope.SESSION, sessionId).withMaterializedSnapshot(materialized, now))
            if (nextCwd != entity.workspaceCwd || nextBinding != entity.workspaceBindingId) {
                sessionDao.upsert(entity.copy(workspaceCwd = nextCwd, workspaceBindingId = nextBinding))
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
        if (deleted.isNotEmpty()) {
            runSuspendCatching { attachments.sweepOrphans() }
                .onFailure { MineLog.w("SessionRepository", "删除会话后清扫孤儿附件失败", it) }
        }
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

    override suspend fun setAssistant(id: String, assistantId: String?) {
        sessionDao.setAssistant(id, assistantId?.takeIf { it.isNotBlank() })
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

    private suspend fun readGlobal(): AgentConfigBaseline =
        configDao.get(ConfigScope.GLOBAL.name, "").globalConfig()

    // 单会话配置投影
    private suspend fun configOf(sessionId: String) = configDao.get(ConfigScope.SESSION.name, sessionId)

    // 列表投影：配置层一次取齐再按 ownerId 配
    private fun List<SessionEntity>.toDomainList(
        configRows: List<AgentConfigEntity>,
        global: AgentConfigBaseline,
    ): List<ChatSession> {
        if (isEmpty()) return emptyList()
        val configs = configRows.associateBy { it.ownerId }
        return map { it.withConfig(configs[it.id], global) }
    }
}
