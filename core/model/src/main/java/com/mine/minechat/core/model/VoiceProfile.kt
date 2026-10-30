package com.mine.minechat.core.model

/** 语音配置方向：合成（文本→音频）/ 识别（音频→文本）。 */
enum class VoiceKind { TTS, ASR }

/**
 * 一条语音配置（**独立实体，不引用聊天的 [Provider]**）。
 *
 * ## 为什么不复用 Provider
 *
 * 语音服务商与聊天服务商虽然都叫「OpenAI 兼容」，但**不是同一批东西**：
 * 聊天提供商指向 `/chat/completions`，语音提供商指向 `/audio/speech`；
 * 用户很可能「聊天用 A 家的 key，语音用 B 家的 key」，甚至语音用的是自建 CosyVoice。
 * 强行共用一个 Provider 表会让两边互相污染（改语音的 baseUrl 把聊天打瘫）。
 *
 * 故这里自带 [baseUrl] / [apiKey]，与聊天提供商完全独立。
 *
 * ## 为什么是「列表里多条」
 *
 * 每个配置 = 一套可用的语音服务（某家的 key + 某个模型 + 某个音色）。
 * 用户可能同时配「便宜的中文 TTS」和「高质量的情感 TTS」，或分别给中英文各配一条。
 * 每条都是**可挂载单元**——将来助手/会话选择用哪一条。
 *
 * [kind] 决定它出现在哪个页签：TTS 与 ASR 的字段不同（音色/格式只属 TTS），
 * 混在一个列表里会让编辑页充满无关字段。
 */
data class VoiceProfile(
    val id: String,
    /** 展示名（用户自取，如「硅基流动-中文女声」）；空则由界面兜底为模型名 */
    val name: String = "",
    val kind: VoiceKind = VoiceKind.TTS,
    /** 服务基址；空 = 该 kind 的默认地址（见 [defaultBaseUrl]） */
    val baseUrl: String = "",
    val apiKey: String = "",
    /** 端点路径；空 = 该 kind 的默认路径（见 [defaultPath]） */
    val path: String = "",
    /** 模型 wire 名（如 `tts-1` / `FunAudioLLM/CosyVoice2-0.5B` / `whisper-1`） */
    val model: String = "",
    /** 音色（仅 TTS；空 = 服务端默认音色） */
    val voice: String = "",
    /** 音频容器格式（仅 TTS） */
    val format: String = DEFAULT_FORMAT,
    /** 单段字符上限（仅 TTS；分段器输入） */
    val maxCharsPerSegment: Int = DEFAULT_MAX_CHARS_PER_SEGMENT,
) {
    /** 实际使用的基址（配置优先、默认兜底、去尾斜杠）。 */
    val effectiveBaseUrl: String
        get() = baseUrl.ifBlank { defaultBaseUrl(kind) }.trimEnd('/')

    /** 实际使用的端点路径（配置优先、默认兜底、规范前导斜杠）。 */
    val effectivePath: String
        get() {
            val p = path.ifBlank { defaultPath(kind) }.trimStart('/')
            return if (p.isEmpty()) "" else "/$p"
        }

    /** 展示名兜底：自取名 → 模型名 → 占位。 */
    val displayName: String
        get() = name.takeIf { it.isNotBlank() }
            ?: model.takeIf { it.isNotBlank() }
            ?: "未命名"

    /** 是否可用 = 有基址与模型（密钥可空——自建服务常常不鉴权）。 */
    val ready: Boolean get() = effectiveBaseUrl.isNotBlank() && model.isNotBlank()

    companion object {
        const val DEFAULT_FORMAT = "mp3"

        /**
         * 分段默认 3000 字符。OpenAI 硬上限 4096，减标点余量留 3000；
         * MiniMax 官方也建议超 3000 改流式。**保守取小**——超限是硬 400，多切几段只是多一次请求。
         */
        const val DEFAULT_MAX_CHARS_PER_SEGMENT = 3000

        const val MIN_CHARS_PER_SEGMENT = 200
        const val MAX_CHARS_PER_SEGMENT = 128_000

        /** 各方向的默认基址（用户留空时用）。 */
        fun defaultBaseUrl(kind: VoiceKind): String = when (kind) {
            VoiceKind.TTS, VoiceKind.ASR -> "https://api.openai.com/v1"
        }

        /** 各方向的默认端点路径（用户留空时用）。 */
        fun defaultPath(kind: VoiceKind): String = when (kind) {
            VoiceKind.TTS -> "/audio/speech"
            VoiceKind.ASR -> "/audio/transcriptions"
        }
    }
}
