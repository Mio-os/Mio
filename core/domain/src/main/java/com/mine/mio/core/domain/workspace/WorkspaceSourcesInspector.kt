package com.mine.mio.core.domain.workspace

import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.SessionConfig

// 会话工作区说明文档与工作区技能只读快照（供配置弹窗展示，支持本地与远端节点统一投影）。
data class WorkspaceSourcesSnapshot(
    val instructions: List<Pair<String, Boolean>> = emptyList(),
    val skills: List<String> = emptyList(),
    val notices: List<WorkspaceInstructionNotice> = emptyList(),
)

interface WorkspaceSourcesInspector {
    suspend fun inspect(sessionId: String, config: SessionConfig): WorkspaceSourcesSnapshot?
}

class LocalWorkspaceSourcesInspector(
    private val workspaceSource: WorkspaceSource,
    private val workspaceSkills: WorkspaceSkillSource?,
    private val presets: PresetRepository?,
) : WorkspaceSourcesInspector {
    override suspend fun inspect(sessionId: String, config: SessionConfig): WorkspaceSourcesSnapshot? {
        val run = workspaceSource.open(sessionId, config) ?: return null
        val preset = config.presetId.takeIf { it.isNotBlank() }?.let { presets?.getById(it) }
        val families = preset?.let(WorkspacePrompt::instructionFamilies).orEmpty()
        val inspection = run.inspectRoot()
        val instructions = inspection.documents
            .groupBy { it.file.path }
            .map { (path, docs) -> path to docs.any { it.family in families } }
        val skills = workspaceSkills?.list(run).orEmpty().map { it.id }
        return WorkspaceSourcesSnapshot(
            instructions = instructions,
            skills = skills,
            notices = inspection.notices,
        )
    }
}
