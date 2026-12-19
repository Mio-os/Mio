package com.mine.mio.feature.skill

import com.mine.mio.core.model.SkillSummary
import com.mine.mio.core.model.UnifiedSkillItem

// 技能列表页 UiState：自定义技能摘要 + 只读外部技能目录（插件附带 / MCP 远端，不含工具组）+ 弹窗瞬时态
data class SkillListUiState(
    val summaries: List<SkillSummary> = emptyList(),
    val catalog: List<UnifiedSkillItem> = emptyList(),
    val loading: Boolean = true,
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val deleteTarget: SkillSummary? = null,
    val error: String? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
    val externalSkills: List<UnifiedSkillItem>
        get() = catalog.filter {
            it.source.equals("plugin", ignoreCase = true) ||
                it.source.equals("mcp", ignoreCase = true)
        }
    val hasAnySkill: Boolean get() = summaries.isNotEmpty() || externalSkills.isNotEmpty()
}
