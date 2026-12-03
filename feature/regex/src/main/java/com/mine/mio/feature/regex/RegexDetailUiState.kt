package com.mine.mio.feature.regex

import com.mine.mio.core.model.RegexPlacement

// 显示正则脚本编辑器状态：精简纯显示字段；scriptId 空串 = 新建模式。
data class RegexDetailUiState(
    val loaded: Boolean = false,
    val exists: Boolean = false,
    val scriptId: String = "",
    val ownerAssistantId: String? = null,
    val name: String = "",
    val findRegex: String = "",
    val replaceString: String = "",
    val trimStringsText: String = "",
    val placements: Set<RegexPlacement> = emptySet(),
    val minDepthText: String = "",
    val maxDepthText: String = "",
) {
    val isCreateMode: Boolean get() = scriptId.isBlank()
    val canSave: Boolean get() = !isCreateMode || name.isNotBlank() || findRegex.isNotBlank()
}
