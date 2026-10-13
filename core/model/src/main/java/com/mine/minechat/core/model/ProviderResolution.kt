package com.mine.minechat.core.model

/**
 * 「当前协议」解析：助手绑定的聊天模型 → 归属提供商 → API 协议类型。
 *
 * 为什么要这一层：思考配置按协议各存一份（见 [ThinkingConfig]），而**请求侧与页面侧必须解析出同一个协议**，
 * 否则页面显示的档位与实际发出的参数不是同一份（静默不一致）。请求侧的解析点在 `ChatGenerationRunner`
 * （模型/提供商按 id 直取，本就有），页面侧只能从「模型清单 + 提供商清单」两张表里推——本函数就是那一处。
 *
 * [modelId] 语义与请求侧逐字对齐：`selection.currentModelId.ifBlank { assistant.modelId }` 的结果。
 * 返回 null = 未选模型 / 模型已删 / 提供商已删 ⇒ 调用方按 [ProviderType.OpenAI] 口径兜底
 * （与「未配置即历史默认形态」一致；请求侧此时根本走不到注入那一步，早在上游报「未选择模型」）。
 *
 * ⚠ 归属一律按 `providerId` 直取（[ModelInfo] 的 `providerName` 只是展示字段，禁止拿它定位——
 * 重名提供商坍缩是已铲除的历史缺陷）。
 */
fun providerTypeOf(
    modelId: String,
    models: List<ModelInfo>,
    providers: List<Provider>,
): ProviderType? {
    if (modelId.isBlank()) return null
    val model = models.firstOrNull { it.id == modelId } ?: return null
    return providers.firstOrNull { it.id == model.providerId }?.type
}