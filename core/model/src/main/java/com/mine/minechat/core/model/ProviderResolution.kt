package com.mine.minechat.core.model

// 「当前协议」解析：聊天模型 → 归属提供商 → API 协议类型；请求侧与页面侧共用同一判据
// 返回 null = 未选/已删 ⇒ 调用方按 OpenAI 口径兜底；归属一律按 providerId 直取
fun providerTypeOf(
    modelId: String,
    models: List<ModelInfo>,
    providers: List<Provider>,
): ProviderType? {
    if (modelId.isBlank()) return null
    val model = models.firstOrNull { it.id == modelId } ?: return null
    return providers.firstOrNull { it.id == model.providerId }?.type
}
