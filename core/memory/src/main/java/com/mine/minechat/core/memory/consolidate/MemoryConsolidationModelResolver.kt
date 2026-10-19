package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Provider

/**
 * 沉淀整理的模型解析（方案 §3.6）：模型 = 会话当前模型（回退助手默认），
 * 须 CHAT 类型 + TOOL 能力 + OpenAI 兼容 wire + 服务商启用，否则跳过并回可读原因
 * （「专用整理模型」= 二期拍板项，M1 不做）。
 */
internal data class MemoryModelContext(
    val wireId: String = "",
    val provider: Provider? = null,
    val error: String? = null,
)

internal suspend fun resolveConsolidationModel(
    modelRepo: ModelRepository,
    providerRepo: ProviderRepository,
    modelId: String?,
): MemoryModelContext {
    if (modelId.isNullOrBlank()) return MemoryModelContext(error = "未绑定聊天模型，跳过本次整理。")
    val model = modelRepo.getById(modelId)
        ?: return MemoryModelContext(error = "模型已不存在（id=$modelId），跳过本次整理。")
    if (model.type != ModelType.CHAT) return MemoryModelContext(error = "模型非聊天类型，跳过本次整理。")
    if (ModelAbility.TOOL !in model.abilities) {
        return MemoryModelContext(error = "当前模型不支持工具调用（缺 TOOL 能力），跳过本次整理。")
    }
    val provider = providerRepo.getById(model.providerId)
        ?: return MemoryModelContext(error = "模型所属服务商不存在，跳过本次整理。")
    if (provider.type != com.mine.minechat.core.model.ProviderType.OpenAI) {
        return MemoryModelContext(error = "整理仅支持 OpenAI 兼容服务商（当前 ${provider.type}），跳过本次整理。")
    }
    if (!provider.enabled) return MemoryModelContext(error = "服务商已禁用，跳过本次整理。")
    return MemoryModelContext(wireId = model.wireId, provider = provider)
}
