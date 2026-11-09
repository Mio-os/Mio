package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AutomationRunDao
import com.mine.minechat.core.database.dao.AutomationTaskDao
import com.mine.minechat.core.database.entity.AutomationRunEntity
import com.mine.minechat.core.database.entity.AutomationTaskEntity
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ReturnPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString

// 自动化仓库实现：entity ↔ domain 映射 + triggers JSON 数组序列化 + CRUD + run 历史 + TTL。
// 2026-11-09 v2：trigger 单对象 → triggers 数组（主库 v52 清库重建，旧格式行不共存）；三件套三列。
class AutomationRepositoryImpl(
    private val taskDao: AutomationTaskDao,
    private val runDao: AutomationRunDao,
) : AutomationRepository {

    private val json = Json { ignoreUnknownKeys = true }
    private val triggerList = ListSerializer(AutomationTrigger.serializer())
    private val stringList = ListSerializer(String.serializer())

    override val tasks: Flow<List<AutomationTask>> =
        taskDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    override suspend fun getById(id: String): AutomationTask? =
        taskDao.getById(id)?.toDomain()

    override suspend fun upsert(task: AutomationTask) {
        taskDao.upsert(task.toEntity())
    }

    override suspend fun delete(id: String) {
        taskDao.delete(id)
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

    private fun AutomationTaskEntity.toDomain() = AutomationTask(
        id = id,
        title = title,
        prompt = prompt,
        kind = AutomationKind.valueOf(kind),
        enabled = enabled,
        triggers = runCatching { json.decodeFromString(triggerList, triggersJson) }
            .getOrDefault(emptyList()),
        anchorType = anchorType,
        anchorId = anchorId,
        execution = ExecutionKind.valueOf(execution),
        returnPolicy = ReturnPolicy.valueOf(returnPolicy),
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
    )

    private fun AutomationTask.toEntity() = AutomationTaskEntity(
        id = id,
        title = title,
        prompt = prompt,
        kind = kind.name,
        enabled = enabled,
        triggersJson = json.encodeToString(triggerList, triggers),
        anchorType = anchorType,
        anchorId = anchorId,
        execution = execution.name,
        returnPolicy = returnPolicy.name,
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
