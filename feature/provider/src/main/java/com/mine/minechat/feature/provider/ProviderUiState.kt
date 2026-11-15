package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.Provider

// 提供商列表页状态：新建两步（模板弹层 → 名称弹窗）+ 删除确认弹窗。
data class ProviderUiState(
    val providers: List<Provider> = emptyList(),
    val showTemplateSheet: Boolean = false,
    val showDeleteDialog: Boolean = false,
    val deleteTargetId: String = "",
    val deleteTargetName: String = "",
)
