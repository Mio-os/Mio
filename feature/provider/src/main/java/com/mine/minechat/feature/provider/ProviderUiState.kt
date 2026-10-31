package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType

/**
 * 提供商列表页状态（不可变）。含新建**两步** + 删除确认弹窗（三点弹层触发）。
 *
 * 新建两步（用户令 2026-10-31，与语音页同构）：点加号先弹**底部格式弹层**
 * （[showFormatSheet]），选完再问名称（[showCreateDialog]）。
 */
data class ProviderUiState(
    val providers: List<Provider> = emptyList(),
    /** 第一步：底部格式弹层（四档：Chat Completions / Responses / Gemini / Claude）。 */
    val showFormatSheet: Boolean = false,
    /** 第二步：名称弹窗（格式已定，创建即定型）。 */
    val showCreateDialog: Boolean = false,
    val createType: ProviderType = ProviderType.OpenAI,
    val createName: String = "",
    val showDeleteDialog: Boolean = false,
    val deleteTargetId: String = "",
    val deleteTargetName: String = "",
) {
    val canCreate: Boolean get() = createName.isNotBlank()
}
