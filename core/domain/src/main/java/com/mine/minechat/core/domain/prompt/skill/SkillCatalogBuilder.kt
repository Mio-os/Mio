package com.mine.minechat.core.domain.prompt.skill

import com.mine.minechat.core.domain.repository.SkillRepository

// 技能目录池构造器（{{skill}} 宏取值源，#72 M6 L1）：suspend 侧预取全部技能的「名字：描述」行。
// 只承载描述不承载正文（正文命中后由 skill 工具按需加载）；顺序 = 仓库扫描序（目录名不区分大小写升序）；
// **只收 SKILL.md 在场的技能**（缺 SKILL.md = 不可加载，进目录只会误导模型命中后调 skill 失败）；
// 空目录/未装配 = 空串（宏已注册 ⇒ 不泄漏 {{skill}} 原文）。
object SkillCatalogBuilder {

    suspend fun build(repo: SkillRepository): String =
        repo.list().summaries
            .filter { it.hasSkillMd }
            .joinToString("\n") { "· ${it.name}：${it.description}" }
}
