package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.FlowExecutionRepository
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.SessionForkRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.tool.PluginAutomationTaskDto
import com.mine.mio.core.domain.tool.PluginFlowExecutionSummary
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginSkillSummaryDto
import com.mine.mio.core.domain.tool.PluginWorkEnvFileEntryDto
import com.mine.mio.core.domain.tool.PluginWorkEnvFileTextDto
import com.mine.mio.core.domain.tool.PluginWorkEnvSummary
import com.mine.mio.core.domain.tool.PluginWorkspaceApi
import com.mine.mio.core.model.AutomationAction
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ExecutionKind
import com.mine.mio.core.model.FlowGraph
import kotlinx.coroutines.flow.first
import java.util.UUID

// Batch B 宿主实现（core:runtime）：直连工作环境、流程、自动化、技能与会话分叉仓库。
class PluginWorkspaceApiImpl(
    private val workEnvs: WorkEnvRepository,
    private val workEnvFiles: WorkEnvFileRepository,
    private val flows: FlowRepository,
    private val flowExecutions: FlowExecutionRepository,
    private val automations: AutomationRepository,
    private val skills: SkillRepository,
    private val sessionForks: SessionForkRepository,
    private val sessions: SessionRepository,
    private val triggerTask: suspend (taskId: String, sessionId: String) -> String = { _, _ ->
        throw IllegalStateException("自动化手动触发器未装配")
    },
) : PluginWorkspaceApi {

    override suspend fun listWorkEnvs(): List<PluginWorkEnvSummary> =
        workEnvs.workEnvs.first().map { PluginWorkEnvSummary(it.id, it.name, it.createdAt, it.updatedAt) }

    override suspend fun listWorkEnvFiles(envId: String, relPath: String): List<PluginWorkEnvFileEntryDto>? =
        workEnvFiles.listDir(envId.trim(), relPath.trim())?.map {
            PluginWorkEnvFileEntryDto(it.name, it.relPath, it.isDirectory, it.sizeBytes, it.lastModified)
        }

    override suspend fun readWorkEnvText(envId: String, relPath: String): PluginWorkEnvFileTextDto? =
        workEnvFiles.readText(envId.trim(), relPath.trim())?.let {
            PluginWorkEnvFileTextDto(it.text, it.truncated, it.totalBytes, it.binary, it.encoding)
        }

    override suspend fun createWorkEnv(name: String): PluginWorkEnvSummary {
        val created = workEnvs.create(name.trim().ifBlank { throw IllegalArgumentException("工作区名称不能为空") })
        return PluginWorkEnvSummary(created.id, created.name, created.createdAt, created.updatedAt)
    }

    override suspend fun writeWorkEnvText(envId: String, relPath: String, content: String): Boolean =
        workEnvFiles.writeText(envId.trim(), relPath.trim(), content)

    override suspend fun deleteWorkEnvFile(envId: String, relPath: String): Boolean =
        workEnvFiles.delete(envId.trim(), relPath.trim())

    override suspend fun listFlows(): List<FlowGraph> = flows.flows.first()

    override suspend fun getFlow(id: String): FlowGraph? = flows.getById(id.trim())

    override suspend fun saveFlow(graph: FlowGraph): FlowGraph {
        val id = graph.id.trim().ifBlank { UUID.randomUUID().toString() }
        val name = graph.name.trim().ifBlank { throw IllegalArgumentException("流程名称不能为空") }
        val target = graph.copy(id = id, name = name)
        flows.save(target)
        return target
    }

    override suspend fun deleteFlow(id: String): Boolean {
        val key = id.trim()
        if (flows.getById(key) == null) return false
        flows.delete(key)
        return true
    }

    override suspend fun listFlowExecutions(sessionId: String): List<PluginFlowExecutionSummary> =
        flowExecutions.observe(sessionId.trim()).first().map { ex ->
            PluginFlowExecutionSummary(
                runId = ex.id,
                flowId = ex.graph.id,
                flowName = ex.graph.name,
                sessionId = ex.sessionId,
                status = ex.status.name.lowercase(),
                startedAt = ex.startedAt,
                error = ex.error,
            )
        }

    override suspend fun listAutomations(): List<PluginAutomationTaskDto> =
        automations.tasks.first().map(::toAutomationDto)

    override suspend fun getAutomation(id: String): PluginAutomationTaskDto? =
        automations.getById(id.trim())?.let(::toAutomationDto)

    override suspend fun upsertAutomation(task: PluginAutomationTaskDto): PluginAutomationTaskDto {
        val now = System.currentTimeMillis()
        val id = task.id.trim().ifBlank { UUID.randomUUID().toString() }
        val existing = automations.getById(id)
        val title = task.title.trim().ifBlank { throw IllegalArgumentException("任务标题不能为空") }
        val model = (existing ?: AutomationTask(
            id = id,
            title = title,
            anchorType = task.anchorType.uppercase().ifBlank { "GLOBAL" },
            anchorId = task.anchorId.trim(),
            createdAt = now,
            updatedAt = now,
        )).copy(
            title = title,
            kind = if (task.kind.equals("system", ignoreCase = true)) AutomationKind.SYSTEM else AutomationKind.USER,
            enabled = task.enabled,
            anchorType = task.anchorType.uppercase().ifBlank { "GLOBAL" },
            anchorId = task.anchorId.trim(),
            execution = ExecutionKind.entries.firstOrNull { it.name.equals(task.execution, ignoreCase = true) } ?: ExecutionKind.CHILD,
            modelId = task.modelId.trim(),
            presetId = task.presetId.trim(),
            action = AutomationAction.entries.firstOrNull { it.name.equals(task.action, ignoreCase = true) } ?: AutomationAction.PROMPT,
            recurring = task.recurring,
            updatedAt = now,
        )
        automations.upsert(model)
        return toAutomationDto(model)
    }

    override suspend fun deleteAutomation(id: String): Boolean {
        val key = id.trim()
        if (automations.getById(key) == null) return false
        automations.delete(key)
        return true
    }

    override suspend fun triggerAutomation(taskId: String, sessionId: String): String =
        triggerTask(taskId.trim(), sessionId.trim())

    override suspend fun listSkills(): List<PluginSkillSummaryDto> {
        val userSkills = skills.list().summaries.map {
            PluginSkillSummaryDto(it.name, it.description, it.fileCount, it.hasSkillMd, bundled = false)
        }
        val bundled = skills.listBundled().map {
            PluginSkillSummaryDto(it.id, it.description, 1, hasSkillMd = true, bundled = true, sourceLabel = it.sourceLabel)
        }
        return userSkills + bundled
    }

    override suspend fun readSkill(name: String, relPath: String): String? {
        val key = name.trim()
        val path = relPath.trim().ifEmpty { "SKILL.md" }
        return skills.readText(key, path) ?: if (path == "SKILL.md") skills.readBundled(key) else null
    }

    override suspend fun writeSkill(name: String, relPath: String, content: String): Boolean {
        val key = name.trim()
        val path = relPath.trim().ifEmpty { "SKILL.md" }
        if (skills.tree(key, "") == null) skills.create(key)
        return skills.writeText(key, path, content)
    }

    override suspend fun deleteSkill(name: String): Boolean = skills.delete(name.trim())

    override suspend fun forkSession(sourceSessionId: String): PluginSessionSummary? {
        val newId = sessionForks.branchSession(sourceSessionId.trim()) ?: return null
        val s = sessions.getById(newId) ?: return PluginSessionSummary(newId, "", "")
        return PluginSessionSummary(s.id, s.title, s.assistantId, s.modelId, s.pinned, s.createdAt, s.updatedAt)
    }

    private fun toAutomationDto(t: AutomationTask) = PluginAutomationTaskDto(
        id = t.id,
        title = t.title,
        kind = t.kind.name.lowercase(),
        enabled = t.enabled,
        anchorType = t.anchorType,
        anchorId = t.anchorId,
        execution = t.execution.name.lowercase(),
        modelId = t.modelId,
        presetId = t.presetId,
        action = t.action.name.lowercase(),
        recurring = t.recurring,
        runCount = t.runCount,
        lastRunAt = t.lastRunAt,
        nextFireAt = t.nextFireAt,
    )
}
