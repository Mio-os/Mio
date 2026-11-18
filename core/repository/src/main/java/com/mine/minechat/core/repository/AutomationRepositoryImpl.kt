package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.database.dao.AutomationRoundCursorDao
import com.mine.minechat.core.database.dao.PresetDao
import com.mine.minechat.core.database.dao.SessionDao
import com.mine.minechat.core.database.entity.AgentConfigEntity
import com.mine.minechat.core.database.entity.AutomationRoundCursorEntity
import com.mine.minechat.core.model.AgentConfigOverrides
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionType
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import com.mine.minechat.core.database.dao.AutomationRunDao
import com.mine.minechat.core.database.dao.AutomationTaskDao
import com.mine.minechat.core.database.entity.AutomationRunEntity
import com.mine.minechat.core.database.entity.AutomationTaskEntity
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.AutomationCreateResult
import com.mine.minechat.core.domain.repository.AutomationScopeResult
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.isSupportedSetup
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTarget
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ExecutionKind
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

class AutomationRepositoryImpl(
    private val taskDao: AutomationTaskDao,
    private val runDao: AutomationRunDao,
    private val cursors: AutomationRoundCursorDao,
    private val configs: AgentConfigDao,
    private val presets: PresetDao,
    private val sessions: SessionDao,
    private val tx: TransactionRunner,
) : AutomationRepository {

    private val json = Json { ignoreUnknownKeys = true }
    override val tasks: Flow<List<AutomationTask>> = combine(
        taskDao.observeAll(),
        configs.observeByScope(ConfigScope.AUTOMATION.name),
        configs.observeByScope(ConfigScope.ASSISTANT.name),
        configs.observe(ConfigScope.GLOBAL.name, ""),
        presets.observeAll(),
    ) { rows, taskConfigs, assistantConfigs, global, presetRows ->
        val taskById = taskConfigs.associateBy { it.ownerId }
        val assistants = assistantConfigs.associateBy { it.ownerId }
        val available = presetRows.mapTo(hashSetOf()) { it.id }
        val base = global.globalConfig()
        rows.filter { it.kind != AutomationKind.SYSTEM.name || it.id == com.mine.minechat.core.model.MEMORY_CONSOLIDATION_TASK_ID }
            .map { row ->
                val defaults = assistants[row.configBaseOwnerId]?.resolve(base) ?: base
                val config = taskById[row.id]?.resolve(defaults) ?: defaults
                row.toDomain(config, config.values.presetId in available)
            }
    }

    override suspend fun getById(id: String): AutomationTask? = tx.run { readTask(id) }

    override fun observeConfigBases() = combine(
        configs.observe(ConfigScope.GLOBAL.name, ""),
        configs.observeByScope(ConfigScope.ASSISTANT.name),
    ) { global, assistants ->
        val base = global.globalConfig()
        assistants.associate { AgentConfigSource(AgentConfigScope.ASSISTANT, it.ownerId) to it.resolve(base) } +
            (AgentConfigSource(AgentConfigScope.GLOBAL) to base)
    }

    override suspend fun createWithBindings(
        task: AutomationTask,
        overrides: AgentConfigOverrides,
        sessionAssistantId: String?,
    ) = tx.run {
        if (task.anchorType == "SESSION" && !matchesSession(task.anchorId, sessionAssistantId)) {
            return@run AutomationCreateResult.MISSING_SESSION
        }
        val row = configRow(ConfigScope.AUTOMATION, task.id).withOverrides(overrides, task.updatedAt)
        val presetId = row.resolve(baseConfig(task.configBase)).values.presetId
        if (presetId.isBlank() || presets.getById(presetId) == null) {
            return@run AutomationCreateResult.PRESET_REQUIRED
        }
        taskDao.upsert(task.toEntity())
        if (overrides.fields.isNotEmpty()) configs.upsert(row)
        AutomationCreateResult.CREATED
    }

    override suspend fun setScope(id: String, target: AutomationTarget) = tx.run {
        val task = taskDao.getById(id) ?: return@run AutomationScopeResult.MISSING_TASK
        if (target is AutomationTarget.Session && !matchesSession(target.id, target.assistantId)) {
            return@run AutomationScopeResult.MISSING_SESSION
        }
        if (task.anchorType != target.anchorType || task.anchorId != target.anchorId) {
            taskDao.upsert(task.copy(
                anchorType = target.anchorType,
                anchorId = target.anchorId,
                updatedAt = maxOf(System.currentTimeMillis(), task.updatedAt + 1),
            ))
        }
        AutomationScopeResult.APPLIED
    }

    private suspend fun matchesSession(id: String, assistantId: String?): Boolean {
        val session = sessions.getById(id) ?: return false
        return assistantId == null || (session.assistantId == assistantId && session.sessionType == SessionType.MAIN.name)
    }

    private suspend fun readTask(id: String): AutomationTask? {
        val row = taskDao.getById(id) ?: return null
        val defaults = baseConfig(AgentConfigSource(AgentConfigScope.valueOf(row.configBaseScope), row.configBaseOwnerId))
        val config = configs.get(ConfigScope.AUTOMATION.name, id)?.resolve(defaults) ?: defaults
        return row.toDomain(config, config.values.presetId.isNotBlank() && presets.getById(config.values.presetId) != null)
    }

    private suspend fun baseConfig(source: AgentConfigSource) = when (source.scope) {
        AgentConfigScope.ASSISTANT -> configs.assistantBaseline(source.ownerId)
        AgentConfigScope.GLOBAL -> configs.get(ConfigScope.GLOBAL.name, "").globalConfig()
        else -> error("自动化配置来源须为全局或助手")
    }

    override suspend fun upsert(task: AutomationTask) = tx.run {
        val existing = readTask(task.id)
        val row = configs.get(ConfigScope.AUTOMATION.name, task.id) ?: configRow(ConfigScope.AUTOMATION, task.id)
        val base = baseConfig(task.configBase)
        val current = if (existing == null) SessionConfig() else row.resolve(base).values
        val requested = if (existing != null && existing.configBase != task.configBase) current.copy(
            chatModelId = if (task.modelId == existing.modelId) current.chatModelId else task.modelId,
            presetId = if (task.presetId == existing.presetId) current.presetId else task.presetId,
            localTools = if (task.toolGroups == existing.toolGroups) current.localTools else task.toolGroups,
        ) else current.copy(chatModelId = task.modelId, presetId = task.presetId, localTools = task.toolGroups)
        val patched = row.patch(current, requested)
        taskDao.upsert(task.toEntity())
        if (patched != row) configs.upsert(patched)
    }

    override suspend fun setConfigBase(id: String, source: AgentConfigSource) = tx.run {
        require(source.scope == AgentConfigScope.GLOBAL || source.scope == AgentConfigScope.ASSISTANT)
        val task = taskDao.getById(id) ?: return@run
        if (task.configBaseScope != source.scope.name || task.configBaseOwnerId != source.ownerId) {
            taskDao.upsert(task.copy(configBaseScope = source.scope.name, configBaseOwnerId = source.ownerId,
                updatedAt = maxOf(System.currentTimeMillis(), task.updatedAt + 1)))
        }
    }

    override suspend fun updateBinding(
        id: String, field: kotlin.reflect.KProperty1<SessionConfig, *>, transform: ((SessionConfig) -> SessionConfig)?,
    ) = tx.run {
        val task = taskDao.getById(id) ?: return@run
        val source = AgentConfigSource(AgentConfigScope.valueOf(task.configBaseScope), task.configBaseOwnerId)
        val row = configs.get(ConfigScope.AUTOMATION.name, id) ?: configRow(ConfigScope.AUTOMATION, id)
        val value = transform?.invoke(row.resolve(baseConfig(source)).values)
        val next = row.patchField(field.name, value)
        if (next != row) {
            configs.upsert(next)
            taskDao.upsert(task.copy(updatedAt = maxOf(System.currentTimeMillis(), task.updatedAt + 1)))
        }
    }

    override suspend fun claimRounds(
        task: AutomationTask,
        sessionId: String,
        turns: List<Long>,
        threshold: Int,
    ): Boolean = tx.run {
        require(threshold > 0)
        val current = readTask(task.id) ?: return@run false
        if (!current.enabled || current.updatedAt != task.updatedAt || sessions.getById(sessionId) == null) return@run false
        val cursor = cursors.lastClaimed(task.id, sessionId)
        val pending = turns.distinct().sorted().filter { it >= current.createdAt && (cursor == null || it > cursor) }
        val consumed = pending.size / threshold * threshold
        if (consumed == 0) return@run false
        cursors.upsert(AutomationRoundCursorEntity(task.id, sessionId, pending[consumed - 1]))
        true
    }

    override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean = tx.run {
        if (readTask(task.id)?.enabled != true) return@run false
        taskDao.advanceSchedule(task.id, task.updatedAt, task.nextFireAt, nextFireAt, firedAt) == 1
    }

    override suspend fun delete(id: String) {
        tx.run {
            if (taskDao.delete(id) > 0) configs.delete(ConfigScope.AUTOMATION.name, id)
        }
    }

    override fun runsOf(taskId: String): Flow<List<AutomationRun>> =
        runDao.runsOf(taskId).map { rows -> rows.map { it.toDomain() } }

    override suspend fun recordRun(run: AutomationRun) {
        runDao.insert(run.toEntity())
    }

    override suspend fun clearRuns(taskId: String) {
        runDao.clearByTask(taskId)
    }

    override suspend fun deleteByAnchor(anchorId: String) {
        tx.run {
            taskDao.deleteByAnchor(anchorId)
            configs.deleteOrphanTasks()
        }
    }

    override suspend fun sweepRuns(cutoff: Long) {
        runDao.deleteExpiredBefore(cutoff)
    }

    // ---- entity ↔ domain ----

    private fun AutomationTaskEntity.toDomain(resolved: com.mine.minechat.core.model.AgentConfigBaseline, validPreset: Boolean): AutomationTask {
        val config = resolved.values
        val settings = TaskSettings.decode(json, id, triggersJson)
        val task = AutomationTask(
        id = id,
        title = title,
        kind = AutomationKind.valueOf(kind),
        enabled = enabled && validPreset,
        triggers = settings.triggers,
        anchorType = anchorType,
        anchorId = anchorId,
        execution = ExecutionKind.valueOf(execution),
        modelId = config.chatModelId,
        presetId = config.presetId,
        toolGroups = config.localTools,
        recurring = recurring,
        maxRuns = maxRuns,
        createdAt = createdAt,
        updatedAt = updatedAt,
        nextFireAt = nextFireAt,
        lastRunAt = lastRunAt,
        runCount = runCount,
        consecutiveMisses = consecutiveMisses,
        action = settings.action.takeIf { kind == AutomationKind.SYSTEM.name } ?: AutomationAction.PROMPT,
        position = settings.position,
        returnResult = settings.returnResult,
        presetBindingRequired = !validPreset,
        configBase = AgentConfigSource(AgentConfigScope.valueOf(configBaseScope), configBaseOwnerId),
        resolvedConfig = resolved,
        )
        return task.copy(enabled = task.enabled && task.isSupportedSetup())
    }

    private fun AutomationTask.toEntity() = AutomationTaskEntity(
        id = id,
        title = title,
        kind = kind.name,
        enabled = enabled,
        triggersJson = TaskSettings(triggers, action, position, returnResult).encode(json),
        anchorType = anchorType,
        anchorId = anchorId,
        execution = execution.name,
        configBaseScope = configBase.scope.name,
        configBaseOwnerId = configBase.ownerId,
        recurring = recurring,
        maxRuns = maxRuns,
        createdAt = createdAt,
        updatedAt = updatedAt,
        nextFireAt = nextFireAt,
        lastRunAt = lastRunAt,
        runCount = runCount,
        consecutiveMisses = consecutiveMisses,
    )

    private fun AutomationRunEntity.toDomain() = AutomationRun(
        id = id,
        taskId = taskId,
        sessionId = sessionId,
        startedAt = startedAt,
        finishedAt = finishedAt,
        status = AutomationRunStatus.valueOf(status),
        error = error,
        durationMs = durationMs,
        usagePromptTokens = usagePromptTokens,
        usageCompletionTokens = usageCompletionTokens,
        kernelRunId = kernelRunId,
    )

    private fun AutomationRun.toEntity() = AutomationRunEntity(
        id = id,
        taskId = taskId,
        sessionId = sessionId,
        startedAt = startedAt,
        finishedAt = finishedAt,
        status = status.name,
        error = error,
        durationMs = durationMs,
        usagePromptTokens = usagePromptTokens,
        usageCompletionTokens = usageCompletionTokens,
        kernelRunId = kernelRunId,
    )
}
