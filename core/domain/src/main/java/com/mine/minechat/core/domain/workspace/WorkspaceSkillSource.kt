package com.mine.minechat.core.domain.workspace

data class WorkspaceSkill(
    val name: String,
    val description: String,
    val id: String,
    val manifest: String,
    val scope: String,
)

interface WorkspaceSkillSource {
    suspend fun list(run: WorkspaceRun): List<WorkspaceSkill>
}

const val PROJECT_SKILL_RESULT_PREFIX = "项目 Skill（仅本轮）\n"
