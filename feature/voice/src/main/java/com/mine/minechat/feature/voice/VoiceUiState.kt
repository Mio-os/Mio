package com.mine.minechat.feature.voice

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.VoiceSettings

/**
 * 语音服务页 UI 状态。
 *
 * 数据源 = [VoiceSettings]（DataStore `voice_settings`）+ 两类候选清单（提供商 / 模型）。
 *
 * ## 为什么不再有 endpoint 字段
 *
 * 早期版本这里是「用户自填 endpoint 字符串」，但后端最终改成**引用已有 Provider**
 * （端点与密钥从 Provider 取，避免同一把 key 两处配置）。那两个 `ttsEndpoint`/`asrEndpoint`
 * 字段由此成为死字段——页面看着能填、实际写不进任何地方。现在全部对齐真实模型。
 *
 * ## 名字一律读时求值
 *
 * 绑定 id 在候选清单里查不到 ⇒ 返回 null ⇒ 页面显示「未选择」。死引用不炸、也不静默换默认，
 * 与全局配置页同口径。
 */
data class VoiceUiState(
    val settings: VoiceSettings = VoiceSettings(),
    val providers: List<Provider> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
) {
    /** 可选提供商：只有 OpenAI 兼容类型能用于语音（Claude/Gemini 没有这两个端点）。 */
    val voiceProviders: List<Provider> get() = providers.filter { it.enabled }

    val ttsProviderName: String? get() = providers.firstOrNull { it.id == settings.ttsProviderId }?.name

    val asrProviderName: String? get() = providers.firstOrNull { it.id == settings.asrProviderId }?.name

    /**
     * 模型候选：**按所属提供商过滤**。
     *
     * 语音的模型名通常不在明文模型表里（如 `FunAudioLLM/SenseVoiceSmall` 未挂载为 chat 模型），
     * 故候选只是**加速选择**，页面同时允许手填任意模型名——不能把清单当成唯一来源，
     * 否则用户接一个自定义部署就完全没法填。
     */
    val ttsModels: List<ModelInfo> get() = modelsFor(settings.ttsProviderId)

    val asrModels: List<ModelInfo> get() = modelsFor(settings.asrProviderId)

    private fun modelsFor(providerId: String): List<ModelInfo> =
        if (providerId.isBlank()) emptyList() else models.filter { it.providerId == providerId }

    /** TTS 是否可用（提供商 + 模型都填了；音色可空，走服务端默认）。 */
    val ttsReady: Boolean get() = settings.ttsReady

    /** ASR 是否可用。 */
    val asrReady: Boolean get() = settings.asrReady

    /** 分段上限可编辑范围（与存储层夹取区间同源，供滑条/输入框用）。 */
    val segmentRange: IntRange
        get() = VoiceSettings.MIN_CHARS_PER_SEGMENT..VoiceSettings.MAX_CHARS_PER_SEGMENT
}
