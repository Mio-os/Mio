package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType

/** 提供商列表页状态（不可变）。含新建弹窗 + 删除确认弹窗（三点弹层触发）。 */
data class ProviderUiState(
    val providers: List<Provider> = emptyList(),
    val showCreateDialog: Boolean = false,
    val createType: ProviderType = ProviderType.OpenAI,
    val createName: String = "",
    val showDeleteDialog: Boolean = false,
    val deleteTargetId: String = "",
    val deleteTargetName: String = "",
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}