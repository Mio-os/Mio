package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 语音配置方向：合成（TTS）/ 识别（ASR）
@Serializable
enum class VoiceKind { TTS, ASR }

@Serializable
enum class TtsPlaybackMode { Batch, Streaming }

// 一条语音配置的领域视图（存储 = provider + model，本类不落盘；秘密只准住 provider.api_key）
// 每条 = 一套可挂载的语音服务；kind 决定它出现在哪个页签
@Serializable
data class VoiceProfile(
    val id: String,
    // 展示名（用户自取）；空则由界面兜底为模型名
    val name: String = "",
    val kind: VoiceKind = VoiceKind.TTS,
    // 协议族（不是厂商）：决定请求体形态、音频载体与语种字段位置
    val protocol: VoiceProtocol = VoiceProtocol.DEFAULT,
    // 服务基址；空 = 该协议该方向的默认地址
    val baseUrl: String = "",
    val apiKey: String = "",
    // 端点路径；空 = 该协议该方向的默认路径
    val path: String = "",
    // 模型 wire 名（如 tts-1 / mimo-v2.5-asr）
    val model: String = "",
    // 音色（仅 TTS；空 = 服务端默认音色）
    val voice: String = "",
    // 风格指令（仅 TTS；空 = 不发 user 消息）。协议侧语义：MiMo 的 user message，
    // 可写音色描述（voicedesign 模型必填）/语气/语速；合成目标文本永远住 assistant 消息
    val instruction: String = "",
    // 音频容器格式（仅 TTS）
    val format: String = DEFAULT_FORMAT,
    // 单段字符上限（仅 TTS；分段器输入）
    val maxCharsPerSegment: Int = DEFAULT_MAX_CHARS_PER_SEGMENT,
    // 启用中 = 该方向当前正在使用的那一条（每方向至多一条启用，用户在列表三点里切换）
    val enabled: Boolean = false,
    val ttsPlaybackMode: TtsPlaybackMode = TtsPlaybackMode.Batch,
    val voiceDisplayName: String = "",
) {
    // 实际使用的基址（配置优先 → 协议默认兜底 → 去尾斜杠）
    val effectiveBaseUrl: String
        get() = baseUrl.ifBlank { protocol.defaultBaseUrl(kind) }.trimEnd('/')

    // 实际使用的端点路径（配置优先 → 协议默认兜底 → 规范前导斜杠）
    val effectivePath: String
        get() {
            val p = path.ifBlank { protocol.defaultPath(kind) }.trimStart('/')
            return if (p.isEmpty()) "" else "/$p"
        }

    // 展示名兜底：自取名 → 模型名 → 占位
    val displayName: String
        get() = name.takeIf { it.isNotBlank() }
            ?: model.takeIf { it.isNotBlank() }
            ?: "未命名"

    val requiresModel: Boolean
        get() = if (kind == VoiceKind.ASR) protocol.requiresAsrModel else protocol.requiresTtsModel

    val requiresWorkspaceAddress: Boolean
        get() = effectiveBaseUrl.contains("{WorkspaceId}", ignoreCase = true)

    val effectiveTtsFormat: String
        get() = if (protocol.fixedTtsFormat) protocol.defaultTtsFormat else format

    val effectiveVoice: String get() = voice.ifBlank { protocol.defaultVoice }

    val streamingTtsFormat: Pcm16Format?
        get() = protocol.streamingPcm.takeIf { kind == VoiceKind.TTS && ttsPlaybackMode == TtsPlaybackMode.Streaming }

    val configurationIssue: String?
        get() = when {
            !protocol.supports(kind) -> "所选协议不支持此语音方向"
            requiresModel && model.isBlank() ->
                if (protocol == VoiceProtocol.Doubao) "未填资源 ID" else "未填模型"
            effectiveBaseUrl.isBlank() -> "未填服务地址"
            requiresWorkspaceAddress -> "请将服务地址中的 {WorkspaceId} 替换为百炼工作空间 ID"
            protocol.requiresApiKey && apiKey.isBlank() -> "未填 API Key"
            kind == VoiceKind.TTS && protocol.requiresVoice && effectiveVoice.isBlank() -> "未填音色 ID"
            else -> null
        }

    val ready: Boolean get() = configurationIssue == null

    companion object {
        const val DEFAULT_FORMAT = "mp3"

        // 分段默认 3000 字符（OpenAI 硬上限 4096 减余量；保守取小——超限是硬 400）
        const val DEFAULT_MAX_CHARS_PER_SEGMENT = 3000

        const val MAX_CHARS_PER_SEGMENT = 128_000

        // 兼容旧的静态入口：默认协议的默认地址；新代码请用 profile.protocol.defaultBaseUrl(kind)
        fun defaultBaseUrl(kind: VoiceKind): String = VoiceProtocol.DEFAULT.defaultBaseUrl(kind)

        // 同上，默认协议的默认路径
        fun defaultPath(kind: VoiceKind): String = VoiceProtocol.DEFAULT.defaultPath(kind)
    }
}
