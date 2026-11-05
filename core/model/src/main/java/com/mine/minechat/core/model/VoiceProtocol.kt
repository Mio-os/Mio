package com.mine.minechat.core.model

// 语音服务的协议族（不是厂商）：按报文形态划分，决定请求体形态、音频载体与语种字段位置
enum class VoiceProtocol(
    // 界面显示名（协议族，不绑厂商）
    val label: String,
    // 该协议下 TTS 的默认端点路径（空 = 该协议不支持 TTS）
    val defaultTtsPath: String,
    // 该协议下 ASR 的默认端点路径（空 = 该协议不支持 ASR）
    val defaultAsrPath: String,
    // 该协议下 TTS 的默认基址
    val defaultTtsBaseUrl: String,
    // 该协议下 ASR 的默认基址
    val defaultAsrBaseUrl: String,
    // 该协议下 TTS 的默认音频格式（OpenAI 兼容 mp3 / MiMo wav）
    val defaultTtsFormat: String = "mp3",
) {
    // OpenAI 兼容族：/audio/speech + /audio/transcriptions；覆盖 OpenAI、硅基流动、Groq、自建等
    OpenAICompat(
        label = "OpenAI 兼容",
        defaultTtsPath = "/audio/speech",
        defaultAsrPath = "/audio/transcriptions",
        defaultTtsBaseUrl = "https://api.openai.com/v1",
        defaultAsrBaseUrl = "https://api.openai.com/v1",
    ),

    // 小米 MiMo：两方向都走 chat/completions，音频以 base64 data URL 塞进多模态 content；容器仅 wav/mp3
    MiMo(
        label = "小米 MiMo",
        defaultTtsPath = "/chat/completions",
        defaultAsrPath = "/chat/completions",
        defaultTtsBaseUrl = "https://api.xiaomimimo.com/v1",
        defaultAsrBaseUrl = "https://api.xiaomimimo.com/v1",
        defaultTtsFormat = "wav",
    ),
    ;

    // 该协议是否可用于指定方向
    fun supports(kind: VoiceKind): Boolean = when (kind) {
        VoiceKind.TTS -> defaultTtsPath.isNotBlank()
        VoiceKind.ASR -> defaultAsrPath.isNotBlank()
    }

    // 按方向取默认路径
    fun defaultPath(kind: VoiceKind): String = when (kind) {
        VoiceKind.TTS -> defaultTtsPath
        VoiceKind.ASR -> defaultAsrPath
    }

    // 按方向取默认基址
    fun defaultBaseUrl(kind: VoiceKind): String = when (kind) {
        VoiceKind.TTS -> defaultTtsBaseUrl.ifBlank { defaultAsrBaseUrl }
        VoiceKind.ASR -> defaultAsrBaseUrl.ifBlank { defaultTtsBaseUrl }
    }

    companion object {
        // 新配置的默认协议
        val DEFAULT = OpenAICompat
    }
}
