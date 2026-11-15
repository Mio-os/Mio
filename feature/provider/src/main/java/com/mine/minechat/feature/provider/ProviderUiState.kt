package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType

// 提供商列表页状态：新建两步（模板弹层 → 名称弹窗）+ 删除确认弹窗。
data class ProviderUiState(
    val providers: List<Provider> = emptyList(),
    // 第一步：底部模板弹层。
    val showTemplateSheet: Boolean = false,
    // 第二步：名称弹窗。
    val showCreateDialog: Boolean = false,
    val createType: ProviderType = ProviderType.OpenAI,
    val createName: String = "",
    val showDeleteDialog: Boolean = false,
    val deleteTargetId: String = "",
    val deleteTargetName: String = "",
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}
