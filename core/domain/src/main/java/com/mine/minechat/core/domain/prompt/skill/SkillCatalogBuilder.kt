package com.mine.minechat.core.domain.prompt.skill

import com.mine.minechat.core.domain.repository.SkillRepository
import com.mine.minechat.core.domain.workspace.WorkspaceSkill

// 技能目录池构造器（{{skill}} 宏取值源，#72 M6 L1）：suspend 侧预取全部技能的「名字：描述」行。
// 只承载描述不承载正文（正文命中后由 skill 工具按需加载）；顺序 = 仓库扫描序（目录名不区分大小写升序）；
// **只收 SKILL.md 在场的技能**（缺 SKILL.md = 不可加载，进目录只会误导模型命中后调 skill 失败）；
// 空目录/未装配 = 空串（宏已注册 ⇒ 不泄漏 {{skill}} 原文）。
object SkillCatalogBuilder {

    suspend fun build(repo: SkillRepository, project: List<WorkspaceSkill> = emptyList()): String =
        lines(repo, project).joinToString("\n").take(12_000)

    suspend fun lines(repo: SkillRepository, project: List<WorkspaceSkill>): List<String> {
        val projectNames = project.mapTo(hashSetOf()) { it.name }
        val projectLines = project.map { "· ${it.name} [${it.id}]：${it.description}" }
        val globalLines = repo.list().summaries.filter { it.hasSkillMd }.map {
            val id = if (it.name in projectNames) " [global:${it.name}]" else ""
            "· ${it.name}$id：${it.description}"
        }
        return projectLines + globalLines
    }
}
