package com.mine.minechat.feature.regex

import com.mine.minechat.core.model.RegexPlacement

// 正则脚本编辑器状态：全字段草稿；scriptId 空串 = 新建模式，loaded 且 !exists = 脚本已被删
data class RegexDetailUiState(
    val loaded: Boolean = false,
    val exists: Boolean = false,
    val scriptId: String = "",
    val ownerAssistantId: String? = null,
    val name: String = "",
    val findRegex: String = "",
    val replaceString: String = "",
    // 修剪字符串草稿：每行一个
    val trimStringsText: String = "",
    // 生效位置多选，保存时按 code 升序落库
    val placements: Set<RegexPlacement> = emptySet(),
    // 深度下限草稿：空串 = 不限
    val minDepthText: String = "",
    // 深度上限草稿：空串 = 不限
    val maxDepthText: String = "",
    val runOnEdit: Boolean = true,
    val markdownOnly: Boolean = false,
    val promptOnly: Boolean = false,
    val substituteRegex: Boolean = false,
) {
    // 新建模式：名称与查找正则至少填一项才可保存
    val isCreateMode: Boolean get() = scriptId.isBlank()
    val canSave: Boolean get() = !isCreateMode || name.isNotBlank() || findRegex.isNotBlank()
}
