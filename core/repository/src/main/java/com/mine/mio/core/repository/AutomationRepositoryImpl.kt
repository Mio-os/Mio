package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.AutomationRoundCursorDao
import com.mine.mio.core.database.dao.PresetDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.entity.AutomationRoundCursorEntity
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.ConfigScope
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionType
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import com.mine.mio.core.database.dao.AutomationRunDao
import com.mine.mio.core.database.dao.AutomationTaskDao
import com.mine.mio.core.database.entity.AutomationTaskEntity
import com.mine.mio.core.domain.automation.AutomationDeliveryClaim
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.isSupportedSetup
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import java.util.UUID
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
) : AutomationRepository, com.mine.mio.core.domain.automation.AutomationDeliveryLedger {

    private val json = Json { ignoreUnknownKeys = true }
    private val bases = AutomationConfigBases(configs, sessions)
    private val _runChanges = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val runChanges: Flow<Unit> = _runChanges
    override val tasks: Flow<List<AutomationTask>> = combine(
        taskDao.observeAll(),
        configs.observeByScope(ConfigScope.AUTOMATION.name),
        bases.observed,
        presets.observeAll(),
    ) { rows, taskConfigs, defaults, presetRows ->
        val taskById = taskConfigs.associateBy { it.ownerId }
        val available = presetRows.mapTo(hashSetOf()) { it.id }
        rows.filter { it.kind != AutomationKind.SYSTEM.name }
            .map { row ->
                val overrides = taskById[row.id].automationOverrides()
                row.toDomain(json, defaults.get(row.anchorType, row.anchorId), overrides, overrides.presetId() in available)
            }
    }

    override fun observeExecutionError(sessionId: String) = runDao.observeExecutionError(sessionId)

    override suspend fun getById(id: String): AutomationTask? = tx.run { readTask(id) }

    override fun observeConfigBase(anchorType: String, anchorId: String) = bases.observe(anchorType, anchorId)

    override suspend fun createWithBindings(
        task: AutomationTask,
        overrides: AgentConfigOverrides,
        sessionAssistantId: String?,
    ) = tx.run {
        if (task.anchorType == "SESSION" && !matchesSession(task.anchorId, sessionAssistantId)) {
            return@run AutomationCreateResult.MISSING_SESSION
        }
        val normalized = AgentConfigResolver.normalizeAutomationBindings(overrides)
        val presetId = normalized.presetId()
        if (presetId != null && presets.getById(presetId) == null) {
            return@run AutomationCreateResult.PRESET_REQUIRED
        }
        saveNewTask(task.toEntity(json), normalized)
        AutomationCreateResult.CREATED
    }

    override suspend fun copyTask(id: String, title: String) = tx.run {
        val source = taskDao.getById(id) ?: return@run
        val settings = TaskSettings.decode(json, source.id, source.triggersJson)
        val overrides = configs.get(ConfigScope.AUTOMATION.name, id).automationOverrides()
        val now = System.currentTimeMillis()
        val copy = source.copy(
            id = "task-${UUID.randomUUID()}",
            title = title,
            kind = AutomationKind.USER.name,
            enabled = false,
            triggersJson = settings.encode(json),
            createdAt = now,
            updatedAt = now,
            nextFireAt = null,
            lastRunAt = null,
            runCount = 0,
            consecutiveMisses = 0,
        )
        saveNewTask(copy, overrides)
    }

    private suspend fun saveNewTask(task: AutomationTaskEntity, overrides: AgentConfigOverrides) {
        taskDao.upsert(task)
        if (overrides.fields.isNotEmpty()) {
            configs.upsert(configRow(ConfigScope.AUTOMATION, task.id).withOverrides(overrides, task.updatedAt))
        }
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
        if (session.sessionType != SessionType.MAIN.name) return false
        return assistantId.isNullOrBlank() || session.assistantId == assistantId
    }

    private suspend fun readTask(id: String): AutomationTask? = taskDao.getById(id)?.read()

    private suspend fun AutomationTaskEntity.read(): AutomationTask {
        val overrides = configs.get(ConfigScope.AUTOMATION.name, id).automationOverrides()
        return toDomain(json, bases.read(anchorType, anchorId), overrides,
            overrides.presetId()?.let { presets.getById(it) != null } ?: false)
    }

    override suspend fun upsert(task: AutomationTask) = tx.run {
        val stored = taskDao.getById(task.id)
        writeTask(task, stored?.read(), stored)
    }

    override suspend fun updateTask(id: String, change: (AutomationTask) -> AutomationTask) = tx.run {
        val stored = taskDao.getById(id) ?: return@run
        val current = stored.read()
        val next = change(current)
        if (next != current) writeTask(next.copy(updatedAt = maxOf(System.currentTimeMillis(), current.updatedAt + 1)), current, stored)
    }

    private suspend fun writeTask(task: AutomationTask, current: AutomationTask?, stored: AutomationTaskEntity?) {
        val row = configs.get(ConfigScope.AUTOMATION.name, task.id) ?: configRow(ConfigScope.AUTOMATION, task.id)
        val base = current?.resolvedConfig?.values ?: SessionConfig()
        val patched = row.patch(base, base.copy(chatModelId = task.modelId, presetId = task.presetId, localTools = task.toolGroups))
        val checked = if (task.recipe != null && task.enabled && !task.isSupportedSetup()) task.copy(enabled = false) else task
        taskDao.upsert(checked.toEntity(json, stored))
        if (patched != row) configs.upsert(patched)
    }

    override suspend fun updateBinding(
        id: String, field: kotlin.reflect.KProperty1<SessionConfig, *>, transform: ((SessionConfig) -> SessionConfig)?,
    ) = tx.run {
        val row = configs.get(ConfigScope.AUTOMATION.name, id) ?: configRow(ConfigScope.AUTOMATION, id)
        val value = transform?.invoke(AgentConfigResolver.explicitAutomationValues(row.automationOverrides()))
        applyBindingFieldPatch(id, field.name, value)
    }

    override suspend fun patchBindingField(id: String, fieldName: String, values: SessionConfig?) = tx.run {
        applyBindingFieldPatch(id, fieldName, values)
    }

    private suspend fun applyBindingFieldPatch(id: String, fieldName: String, value: SessionConfig?) {
        val task = taskDao.getById(id) ?: return
        val row = configs.get(ConfigScope.AUTOMATION.name, id) ?: configRow(ConfigScope.AUTOMATION, id)
        val next = row.patchField(fieldName, value)
        if (next != row) {
            configs.upsert(next)
            taskDao.upsert(task.copy(updatedAt = maxOf(System.currentTimeMillis(), task.updatedAt + 1)))
        }
    }

    override suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int): Boolean =
        tx.run { claimRoundSlot(task, sessionId, turns, threshold) }

    private suspend fun claimRoundSlot(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int): Boolean {
        require(threshold > 0)
        val current = readTask(task.id) ?: return false
        if (!current.enabled || !current.isSupportedSetup() || current.updatedAt != task.updatedAt ||
            sessions.getById(sessionId) == null
        ) return false
        val cursor = cursors.lastClaimed(task.id, sessionId)
        val pending = turns.distinct().sorted().filter { it >= current.createdAt && (cursor == null || it > cursor) }
        val consumed = pending.size / threshold * threshold
        if (consumed == 0) return false
        cursors.upsert(AutomationRoundCursorEntity(task.id, sessionId, pending[consumed - 1]))
        return true
    }

    override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean =
        tx.run { advanceScheduleSlot(task, nextFireAt, firedAt) }

    private suspend fun advanceScheduleSlot(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean {
        if (readTask(task.id)?.let { it.enabled && it.isSupportedSetup() } != true) return false
        return taskDao.advanceSchedule(task.id, task.updatedAt, task.nextFireAt, nextFireAt, firedAt) == 1
    }

    override suspend fun delete(id: String) {
        val removed = tx.run {
            val count = taskDao.delete(id)
            if (count > 0) configs.delete(ConfigScope.AUTOMATION.name, id)
            count > 0
        }
        if (removed) runDao.deleteByTask(id)
    }

    override suspend fun recordRun(run: AutomationRun) {
        runDao.insert(run.toEntity())
        _runChanges.tryEmit(Unit)
    }

    override suspend fun begin(task: AutomationTask, claim: AutomationDeliveryClaim?, run: AutomationRun): Long? = tx.run {
        val key = run.triggerKey
        if (key != null && runDao.claimed(task.id, key, requireNotNull(run.logicalTarget)) != null) return@run null
        val accepted = when (claim) {
            is AutomationDeliveryClaim.Manual -> taskDao.getById(task.id)?.updatedAt == task.updatedAt
            is AutomationDeliveryClaim.Window -> claimWindow(task, claim)
            is AutomationDeliveryClaim.Scheduled -> advanceScheduleSlot(task, claim.nextFireAt, claim.firedAt)
            null -> taskDao.getById(task.id)?.let { it.enabled && it.updatedAt == task.updatedAt } == true
        }
        if (!accepted) return@run null
        val rowId = runDao.insert(run.toEntity())
        if (rowId <= 0L) return@run null
        _runChanges.tryEmit(Unit)
        rowId
    }

    override suspend fun setTarget(id: Long, sessionId: String) = runDao.setTarget(id, sessionId)
    override suspend fun finish(run: AutomationRun) {
        runDao.finish(run.id, run.status.name, run.error, requireNotNull(run.finishedAt), run.durationMs)
        _runChanges.tryEmit(Unit)
    }

    override suspend fun claimedUsers(taskId: String, sessionId: String): Set<String> =
        cursors.claimedUsers(taskId, sessionId)?.let { json.decodeFromString(it) } ?: emptySet()

    private suspend fun claimWindow(task: AutomationTask, claim: AutomationDeliveryClaim.Window): Boolean {
        if (taskDao.getById(task.id)?.let { it.enabled && it.updatedAt == task.updatedAt } != true) return false
        if (sessions.getById(claim.sessionId) == null) return false
        val previous = claimedUsers(task.id, claim.sessionId)
        if ((claim.eligibleUsers.toSet() - previous).size < claim.threshold) return false
        cursors.upsert(AutomationRoundCursorEntity(task.id, claim.sessionId, cursors.lastClaimed(task.id, claim.sessionId) ?: 0,
            claimedUsers = json.encodeToString(previous + claim.eligibleUsers)))
        return true
    }

    override suspend fun unfinished(): List<AutomationRun> = runDao.unfinishedDeliveries().map { it.toDomain() }

    override suspend fun deleteByAnchor(anchorId: String) {
        tx.run {
            taskDao.deleteByAnchor(anchorId)
            configs.deleteOrphanTasks()
        }
    }

    override suspend fun sweepRuns(cutoff: Long) {
        runDao.deleteExpiredBefore(cutoff)
        runDao.trimPerTask(MAX_RUNS_PER_TASK)
    }

    private companion object {
        const val MAX_RUNS_PER_TASK = 200
    }
}
