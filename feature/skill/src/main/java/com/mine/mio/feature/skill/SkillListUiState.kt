package com.mine.mio.feature.skill

import com.mine.mio.core.model.SkillSummary
import com.mine.mio.core.model.UnifiedSkillItem

// 技能列表页 UiState：自定义技能摘要 + 4 合 1 统一技能目录（插件 / MCP / 内置工具组）+ 弹窗瞬时态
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
    val hasAnySkill: Boolean get() = summaries.isNotEmpty() || catalog.isNotEmpty()
}
