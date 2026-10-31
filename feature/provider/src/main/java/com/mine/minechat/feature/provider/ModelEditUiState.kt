package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.ModelInfo

/**
 * 模型新增/编辑页状态。
 *
 * [modelId] 为空 = 新增（[isEdit] = false）；非空 = 编辑。
 * [draft] 始终是完整 [ModelInfo]：新增时 id 为空，由仓库 upsert 时按 (providerId, wireId) 查重/铸 UUID。
 * [missing] = 路由带来的 modelId 已被删除（页面应立即回退，不回退到“新建”以免误建）。
 */
data class ModelEditUiState(
    val providerId: String = "",
    val modelId: String? = null,
    val draft: ModelInfo = ModelInfo(id = "", wireId = "", name = "", providerId = ""),
    val isEdit: Boolean = false,
    val loaded: Boolean = false,
    val saving: Boolean = false,
    val missing: Boolean = false,
) {
    /** 保存门：模型 ID（wire 名）与显示名都非空，且不在保存中。 */
    val canSave: Boolean
        get() = loaded && !saving && draft.wireId.isNotBlank() && draft.name.isNotBlank()
}
