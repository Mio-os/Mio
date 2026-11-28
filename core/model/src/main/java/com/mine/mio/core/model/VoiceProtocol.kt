package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 语音服务的协议族（不是厂商）：按报文形态划分，决定请求体形态、音频载体与语种字段位置
@Serializable
enum class VoiceProtocol(
    // 界面显示名（协议族，不绑厂商）
    val label: String,
    // 该协议下 TTS 的默认端点路径（空 = 该协议不支持 TTS）
    val defaultTtsPath: String,
    // 该协议下 ASR 的默认端点路径（空 = 该协议不支持 ASR）
    val defaultAsrPath: String = "",
    // 该协议下 TTS 的默认基址
    val defaultTtsBaseUrl: String,
    // 该协议下 ASR 的默认基址
    val defaultAsrBaseUrl: String = "",
    val defaultTtsFormat: String = "mp3",
    val fixedTtsFormat: Boolean = true,
    val requiresTtsModel: Boolean = true,
    val requiresApiKey: Boolean = true,
    val requiresVoice: Boolean = true,
    val defaultModel: String = "",
    val defaultAsrModel: String = "",
    val requiresAsrModel: Boolean = true,
    val defaultVoice: String = "",
    val voiceChoices: Map<String, String> = emptyMap(),
    val maxTtsSegmentChars: Int = VoiceProfile.MAX_CHARS_PER_SEGMENT,
    val supportsInstruction: Boolean = false,
    val streamingPcm: Pcm16Format? = null,
) {
    // OpenAI 兼容族：/audio/speech + /audio/transcriptions；覆盖 OpenAI、硅基流动、Groq、自建等
    OpenAICompat(
        label = "OpenAI 兼容",
        defaultTtsPath = "/audio/speech",
        defaultAsrPath = "/audio/transcriptions",
        defaultTtsBaseUrl = "https://api.openai.com/v1",
        defaultAsrBaseUrl = "https://api.openai.com/v1",
        fixedTtsFormat = false,
        requiresApiKey = false,
        requiresVoice = false,
    ),

    // 小米 MiMo：两方向都走 chat/completions，音频以 base64 data URL 塞进多模态 content；容器仅 wav/mp3
    MiMo(
        label = "小米 MiMo",
        defaultTtsPath = "/chat/completions",
        defaultAsrPath = "/chat/completions",
        defaultTtsBaseUrl = "https://api.xiaomimimo.com/v1",
        defaultAsrBaseUrl = "https://api.xiaomimimo.com/v1",
        defaultTtsFormat = "wav",
        fixedTtsFormat = false,
        requiresApiKey = false,
        requiresVoice = false,
        supportsInstruction = true,
        streamingPcm = Pcm16Format(sampleRate = 24_000, channelCount = 1),
    ),
    Gemini(
        label = "Gemini TTS",
        defaultTtsPath = "/v1beta/interactions",
        defaultTtsBaseUrl = "https://generativelanguage.googleapis.com",
        defaultTtsFormat = "wav",
        defaultModel = "gemini-3.8-flash-lite-tts",
        defaultVoice = "Kore",
        voiceChoices = geminiPrebuiltVoices,
        supportsInstruction = true,
        streamingPcm = Pcm16Format(sampleRate = 24_000, channelCount = 1),
    ),
    DeepSeek(
        label = "DeepSeek",
        defaultTtsPath = "/tools/tts",
        defaultAsrPath = "/tools/asr",
        defaultTtsBaseUrl = "https://api.deepseek.com/v1",
        defaultTtsFormat = "wav",
        requiresTtsModel = false,
        requiresAsrModel = false,
        requiresVoice = false,
        defaultVoice = "stella",
        voiceChoices = mapOf("stella" to "海星（stella）", "tide" to "暗潮（tide）"),
        maxTtsSegmentChars = 5000,
    ),
    MiniMax(
        label = "MiniMax",
        defaultTtsPath = "/t2a_v2",
        defaultTtsBaseUrl = "https://api.minimax.cn/v1",
        defaultModel = "speech-2.8-hd",
        defaultVoice = "male-qn-qingse",
        maxTtsSegmentChars = 10_000,
    ),
    Qwen(
        label = "阿里云",
        defaultTtsPath = "/services/aigc/multimodal-generation/generation",
        defaultTtsBaseUrl = "https://dashscope.aliyuncs.com/api/v1",
        defaultAsrPath = "/chat/completions",
        defaultAsrBaseUrl = "https://{WorkspaceId}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
        defaultAsrModel = "qwen3-asr-flash",
        defaultTtsFormat = "wav",
        defaultModel = "qwen3-tts-flash",
        defaultVoice = "Cherry",
        maxTtsSegmentChars = 600,
    ),
    Grok(
        label = "Grok",
        defaultTtsPath = "/tts",
        defaultTtsBaseUrl = "https://api.x.ai/v1",
        requiresTtsModel = false,
        requiresVoice = false,
        defaultVoice = "eve",
        maxTtsSegmentChars = 60_000,
    ),
    ElevenLabs(
        label = "ElevenLabs",
        defaultTtsPath = "/text-to-speech/{voice_id}",
        defaultTtsBaseUrl = "https://api.elevenlabs.io/v1",
        defaultModel = "eleven_multilingual_v2",
        maxTtsSegmentChars = 3000,
    ),
    StepFun(
        label = "StepFun",
        defaultTtsPath = "/audio/speech",
        defaultTtsBaseUrl = "https://api.stepfun.com/v1",
        defaultAsrPath = "/audio/asr/sse",
        defaultAsrModel = "stepaudio-3-asr-max",
        defaultTtsFormat = "wav",
        defaultModel = "stepaudio-3-tts",
        defaultVoice = "zixinnansheng",
        maxTtsSegmentChars = 1000,
    ),
    FishAudio(
        label = "Fish Audio",
        defaultTtsPath = "/tts",
        defaultTtsBaseUrl = "https://api.fish.audio/v1",
        defaultModel = "s2.1-pro-free",
        maxTtsSegmentChars = 3000,
    ),
    Doubao(
        label = "豆包语音",
        defaultTtsPath = "/tts/unidirectional",
        defaultTtsBaseUrl = "https://openspeech.bytedance.com/api/v3",
        defaultAsrPath = "/auc/bigmodel/recognize/flash",
        defaultAsrModel = "volc.bigasr.auc_turbo",
        defaultModel = "seed-tts-2.0",
        maxTtsSegmentChars = 1000,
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
