package com.mine.mio.feature.provider

import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderKind
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.supportsRelayedImages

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
    val loadError: String? = null,
) {
    val canUseImageUrls: Boolean
        get() = isEdit && provider?.supportsRelayedImages() == true &&
            draft.type == ModelType.CHAT && Modality.IMAGE in draft.inputModalities

    // 保存门：模型 ID 与显示名都非空，且无加载错误、不在保存中。
    val canSave: Boolean
        get() = loaded && loadError == null && !saving && draft.wireId.isNotBlank() && draft.name.isNotBlank()
}
