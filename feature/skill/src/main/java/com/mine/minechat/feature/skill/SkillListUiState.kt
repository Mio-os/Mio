package com.mine.minechat.feature.skill

import com.mine.minechat.core.model.SkillSummary

// 技能列表页 UiState：摘要列表 + 弹窗瞬时态
data class SkillListUiState(
    val summaries: List<SkillSummary> = emptyList(),
    val loading: Boolean = true,
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val createDescription: String = "",
    val deleteTarget: SkillSummary? = null,
    val error: String? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}
