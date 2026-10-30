package com.mine.minechat.core.model

/**
 * 语音（TTS / ASR）的运行配置。
 *
 * ## 为什么复用 [Provider] 而不是另存一套端点+密钥
 *
 * 最初设计是「用户自填 endpoint 字符串」，但那会让密钥存两遍、鉴权逻辑分家：
 * 同一把 key 在「提供商」页配一次、在「语音」页再配一次，任何一边改了另一边不知道。
 *
 * 现在改为**引用已有提供商**：baseUrl 与 apiKey 全从 [Provider] 取，这里只存
 * 「用哪个提供商 / 哪个模型 / 哪个音色」。端点路径（`/audio/speech`）是**协议常量**，
 * 不是用户配置项——换路径意味着换协议，那是另一件事。
 *
 * [providerId] 为空串 = 未接入（与 assistant 的软引用同口径：删提供商不回清，读时过滤）。
 */
data class VoiceSettings(
    /** TTS 用哪个提供商（软引用 provider.id）；空串 = 未接入 */
    val ttsProviderId: String = "",
    /** TTS 模型 wire 名（如 `tts-1` / `FunAudioLLM/CosyVoice2-0.5B`）；空串 = 未填 */
    val ttsModel: String = "",
    /** 音色标识（各家命名不同）；空串 = 用服务端默认音色 */
    val ttsVoice: String = "",
    /** 音频容器格式；mp3 兼容面最广，作为默认 */
    val ttsFormat: String = DEFAULT_FORMAT,
    /**
     * 单次合成的字符上限——**分段器的输入**。
     *
     * 各服务上限差异极大（OpenAI 4096 / 硅基流动 128000 / MiniMax 建议 >3000 改流式），
     * 故由用户按自己接的服务填；这里只给一个保守默认值，不按厂商猜。
     */
    val ttsMaxCharsPerSegment: Int = DEFAULT_MAX_CHARS_PER_SEGMENT,
    /** ASR 用哪个提供商；空串 = 未接入（能力层尚未实现，先留字段保证配置面完整） */
    val asrProviderId: String = "",
    /** ASR 模型 wire 名 */
    val asrModel: String = "",
) {
    /** TTS 是否可用 = 提供商与模型都填了（音色可空，走服务端默认）。 */
    val ttsReady: Boolean get() = ttsProviderId.isNotBlank() && ttsModel.isNotBlank()

    /** ASR 是否可用（能力层未实现，此判据供 UI 与将来消费方共用）。 */
    val asrReady: Boolean get() = asrProviderId.isNotBlank() && asrModel.isNotBlank()

    companion object {
        const val DEFAULT_FORMAT = "mp3"

        /**
         * 分段默认值 = 3000 字符。
         *
         * 取值依据：OpenAI 硬上限 4096，减去标点/空格等切分余量留 3000；
         * MiniMax 官方也建议超 3000 改流式。**保守取小而不是取大**——超限是硬 400，
         * 而多切几段只是多一次请求。
         */
        const val DEFAULT_MAX_CHARS_PER_SEGMENT = 3000

        /** 分段上下界（UI 滚轮与校验共用）。 */
        const val MIN_CHARS_PER_SEGMENT = 200
        const val MAX_CHARS_PER_SEGMENT = 128_000
    }
}
