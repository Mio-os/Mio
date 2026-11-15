package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AutomationRunDao
import com.mine.minechat.core.database.dao.AutomationTaskDao
import com.mine.minechat.core.database.entity.AutomationRunEntity
import com.mine.minechat.core.database.entity.AutomationTaskEntity
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.datastore.AutomationRoundsStore
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationPosition
import com.mine.minechat.core.model.isSupportedSetup
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable

// 自动化仓库实现：任务配置、运行历史和 TTL。
// 2026-11-10 v53：execution 收口两值（DELIVER/CHILD），return_policy 列随清库退役。
class AutomationRepositoryImpl(
    private val taskDao: AutomationTaskDao,
    private val runDao: AutomationRunDao,
    private val roundsStore: AutomationRoundsStore,
) : AutomationRepository {

    private val json = Json { ignoreUnknownKeys = true }
    private val stringList = ListSerializer(String.serializer())

    override val tasks: Flow<List<AutomationTask>> =
        taskDao.observeAll().map { rows -> rows.map { it.toDomain() }.filter { it.kind != AutomationKind.SYSTEM || it.id == com.mine.minechat.core.model.MEMORY_CONSOLIDATION_TASK_ID }.map { task -> task.copy(enabled = task.enabled && task.isSupportedSetup()) } }

    override suspend fun getById(id: String): AutomationTask? =
        taskDao.getById(id)?.toDomain()?.let { task -> task.copy(enabled = task.enabled && task.isSupportedSetup()) }

    override suspend fun upsert(task: AutomationTask) {
        taskDao.upsert(task.toEntity())
    }

    override suspend fun claimRounds(
        task: AutomationTask,
        sessionId: String,
        turns: List<Long>,
        threshold: Int,
    ): Boolean {
        if (turns.size < threshold) return false
        val current = getById(task.id) ?: return false
        if (!current.enabled || current.updatedAt != task.updatedAt) return false
        return roundsStore.claim(task.id, sessionId, task.createdAt, turns, threshold)
    }

    override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean =
        taskDao.advanceSchedule(task.id, task.updatedAt, task.nextFireAt, nextFireAt, firedAt) == 1

    override suspend fun delete(id: String) {
        if (taskDao.delete(id) > 0) roundsStore.deleteTask(id)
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
        taskDao.deleteByAnchor(anchorId)
    }

    override suspend fun sweepRuns(cutoff: Long) {
        runDao.deleteExpiredBefore(cutoff)
    }

    // ---- entity ↔ domain ----

    private fun AutomationTaskEntity.toDomain(): AutomationTask {
        val settings = TaskSettings.decode(json, id, triggersJson)
        val requiresBinding = settings.presetBindingRequired ?: (!settings.action.usesSchedule ||
            kind == AutomationKind.USER.name && settings.action != AutomationAction.PROMPT ||
            prompt.isNotBlank() && settings.action != AutomationAction.MEMORY_CONSOLIDATE)
        return AutomationTask(
        id = id,
        title = title,
        prompt = prompt,
        kind = AutomationKind.valueOf(kind),
        enabled = enabled && presetId.isNotBlank() && !requiresBinding,
        triggers = settings.triggers,
        anchorType = anchorType,
        anchorId = anchorId,
        execution = ExecutionKind.valueOf(execution),
        modelId = modelId,
        presetId = presetId,
        toolGroups = runCatching { json.decodeFromString(stringList, toolGroupsJson) }
            .getOrDefault(emptyList()),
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
        presetBindingRequired = requiresBinding,
        )
    }

    private fun AutomationTask.toEntity() = AutomationTaskEntity(
        id = id,
        title = title,
        prompt = prompt,
        kind = kind.name,
        enabled = enabled,
        triggersJson = TaskSettings(triggers, action, position, returnResult, presetBindingRequired).encode(json),
        anchorType = anchorType,
        anchorId = anchorId,
        execution = execution.name,
        modelId = modelId,
        presetId = presetId,
        toolGroupsJson = json.encodeToString(stringList, toolGroups),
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
    )
}

@Serializable
internal data class TaskSettings(
    val triggers: List<AutomationTrigger>,
    val action: AutomationAction,
    val position: AutomationPosition = AutomationPosition.AFTER_REPLY,
    val returnResult: Boolean = false,
    val presetBindingRequired: Boolean? = null,
) {
    fun encode(json: Json): String = json.encodeToString(serializer(), this)

    companion object {
        private val legacyTriggers = ListSerializer(AutomationTrigger.serializer())

        fun decode(json: Json, id: String, value: String): TaskSettings {
            if (value.trimStart().startsWith('{')) return json.decodeFromString(serializer(), value)
            val action = when (id) {
                com.mine.minechat.core.model.MEMORY_CONSOLIDATION_TASK_ID -> AutomationAction.MEMORY_CONSOLIDATE
                com.mine.minechat.core.model.BEFORE_RUN_KNOWLEDGE_TASK_ID -> AutomationAction.KNOWLEDGE_RETRIEVE
                com.mine.minechat.core.model.AFTER_RUN_IMAGE_TASK_ID -> AutomationAction.REPLY_IMAGE
                else -> AutomationAction.PROMPT
            }
            val triggers = runCatching { json.decodeFromString(legacyTriggers, value) }.getOrDefault(emptyList())
            return TaskSettings(triggers, action)
        }
    }
}
