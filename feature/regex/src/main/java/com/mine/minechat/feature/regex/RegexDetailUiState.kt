package com.mine.minechat.feature.regex

import com.mine.minechat.core.model.RegexPlacement

/**
 * 正则脚本编辑器状态：全字段草稿（数字字段为 String，空串 = 不限/未填）。
 * [scriptId] 空串 = 新建模式（保存时生成 id，[ownerAssistantId] 非 null 则建为助手私有 SCOPED）；
 * [loaded]=true 且 [exists]=false → 脚本已被删除（空态提示）。
 */
data class RegexDetailUiState(
    val loaded: Boolean = false,
    val exists: Boolean = false,
    val scriptId: String = "",
    val ownerAssistantId: String? = null,
    val name: String = "",
    val findRegex: String = "",
    val replaceString: String = "",
    /** 修剪字符串草稿：每行一个（仅对捕获组生效）。 */
    val trimStringsText: String = "",
    /** 生效位置多选（chips），保存时按 code 升序落库。 */
    val placements: Set<RegexPlacement> = emptySet(),
    /** 深度下限草稿：空串 = 不限（null）。 */
    val minDepthText: String = "",
    /** 深度上限草稿：空串 = 不限（null）。 */
    val maxDepthText: String = "",
    val runOnEdit: Boolean = true,
    val markdownOnly: Boolean = false,
    val promptOnly: Boolean = false,
    val substituteRegex: Boolean = false,
) {
    /** 新建模式（保存按钮的可用性判断用：名称与查找正则至少填一项才落库）。 */
    val isCreateMode: Boolean get() = scriptId.isBlank()
    val canSave: Boolean get() = !isCreateMode || name.isNotBlank() || findRegex.isNotBlank()
}
