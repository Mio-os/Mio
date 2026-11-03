package com.mine.minechat.core.model

/** 语音配置方向：合成（文本→音频）/ 识别（音频→文本）。 */
enum class VoiceKind { TTS, ASR }

/**
 * 一条语音配置的**领域视图**（M5 起存储 = `provider` + `model`，本类不再直接落盘）。
 *
 * ## 与 Provider 的关系
 *
 * 持久层里它就是「一个 provider（连接+密钥）+ 一个 type=TTS/ASR 的 model（能力参数）」；
 * 本类由仓库现拼，保留 `baseUrl` / `apiKey` 字段只是为了让 TTS/ASR 网络层与 UI 的入参形状不变。
 * **不要**把本类再存回独立表/DataStore——秘密只准住 `provider.api_key`。
 *
 * ## 为什么语音不复用聊天模型
 *
 * 语音服务商与聊天服务商虽然都叫「OpenAI 兼容」，但**不是同一批东西**：
 * 聊天提供商指向 `/chat/completions`，语音提供商指向 `/audio/speech`；
 * 用户很可能「聊天用 A 家的 key，语音用 B 家的 key」，甚至语音用的是自建 CosyVoice。
 * 持久层按连接复用 provider；语音的端点/音色/格式属于 model 能力参数，不污染聊天模型。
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
    /**
     * **协议族**（不是厂商）：决定请求体形态、音频载体与语种字段位置。
     *
     * 光有可改 path 不够——小米 MiMo 走 `/chat/completions` 且音频是 base64 而非 multipart，
     * 只改路径不改报文必 400。故协议必须显式可选（见 [VoiceProtocol] KDoc）。
     */
    val protocol: VoiceProtocol = VoiceProtocol.DEFAULT,
    /** 服务基址；空 = 该协议该方向的默认地址 */
    val baseUrl: String = "",
    val apiKey: String = "",
    /** 端点路径；空 = 该协议该方向的默认路径 */
    val path: String = "",
    /** 模型 wire 名（如 `tts-1` / `FunAudioLLM/CosyVoice2-0.5B` / `mimo-v2.5-asr`） */
    val model: String = "",
    /** 音色（仅 TTS；空 = 服务端默认音色） */
    val voice: String = "",
    /** 音频容器格式（仅 TTS） */
    val format: String = DEFAULT_FORMAT,
    /** 单段字符上限（仅 TTS；分段器输入） */
    val maxCharsPerSegment: Int = DEFAULT_MAX_CHARS_PER_SEGMENT,
    /**
     * **启用中**（2026-11-03 用户令：选路由用户开关决定，不再取列表第一条）。
     *
     * 语义 = 该方向**当前正在使用**的那一条：每方向至多一条启用；
     * 用户在列表三点里切换。未启用 ⇒ 消费方（语音输入等）不选它。
     * 落盘 = `model.enabled` 列（语音行原先恒写 true 的占位列就此转正）。
     */
    val enabled: Boolean = false,
) {
    /** 实际使用的基址（配置优先 → 协议默认兜底 → 去尾斜杠）。 */
    val effectiveBaseUrl: String
        get() = baseUrl.ifBlank { protocol.defaultBaseUrl(kind) }.trimEnd('/')

    /** 实际使用的端点路径（配置优先 → 协议默认兜底 → 规范前导斜杠）。 */
    val effectivePath: String
        get() {
            val p = path.ifBlank { protocol.defaultPath(kind) }.trimStart('/')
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

        /**
         * 兼容旧的静态入口：默认协议的默认地址。
         *
         * ⚠ 新代码请用 `profile.protocol.defaultBaseUrl(kind)`——这里只服务
         * 「还没选协议」的老数据与测试夹具。
         */
        fun defaultBaseUrl(kind: VoiceKind): String = VoiceProtocol.DEFAULT.defaultBaseUrl(kind)

        /** 同上，默认协议的默认路径。 */
        fun defaultPath(kind: VoiceKind): String = VoiceProtocol.DEFAULT.defaultPath(kind)
    }
}
