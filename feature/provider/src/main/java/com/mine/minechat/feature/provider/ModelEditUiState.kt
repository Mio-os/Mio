package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Modality
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.supportsRelayedImages

// 模型新增/编辑页状态：modelId 空 = 新增；missing = 编辑对象已被删（页面应回退）。
data class ModelEditUiState(
    val providerId: String = "",
    val modelId: String? = null,
    val draft: ModelInfo = ModelInfo(id = "", wireId = "", name = "", providerId = ""),
    val providerType: ProviderType? = null,
    val providerKind: ProviderKind = ProviderKind.MODEL,
    val isEdit: Boolean = false,
    val loaded: Boolean = false,
    val saving: Boolean = false,
    val missing: Boolean = false,
    val provider: Provider? = null,
    val useImageUrls: Boolean = false,
) {
    val canUseImageUrls: Boolean
        get() = isEdit && provider?.supportsRelayedImages() == true &&
            draft.type == ModelType.CHAT && Modality.IMAGE in draft.inputModalities

    // 保存门：模型 ID 与显示名都非空，且不在保存中。
    val canSave: Boolean
        get() = loaded && !saving && draft.wireId.isNotBlank() && draft.name.isNotBlank()
}
