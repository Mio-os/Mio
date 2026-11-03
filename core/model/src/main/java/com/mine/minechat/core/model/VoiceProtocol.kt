package com.mine.minechat.core.model

/**
 * 语音服务的**协议族**（不是厂商）。
 *
 * ## 为什么需要这一轴
 *
 * 光有「可自定义 path」不够：小米 MiMo 的 ASR 走 `/chat/completions`，
 * 但请求体、音频载体（base64 而非 multipart）、语种字段位置**全都不同**。
 * 只改 path 不改协议 = 必 400。
 *
 * 故配置里必须显式选协议族——**用户的意图（换协议）要能表达出来**，
 * 而不是靠猜路径。
 *
 * ## 划分依据 = 报文形态而非厂商名
 *
 * 同一协议族可以有多个厂商（OpenAI / 硅基流动 / Groq / 自建都是 [OpenAICompat]）；
 * 只有当报文结构实质不同时才新增一项。
 */
enum class VoiceProtocol(
    /** 界面显示名（协议族，不绑厂商）。 */
    val label: String,
    /** 该协议下 TTS 的默认端点路径（空 = 该协议不支持 TTS）。 */
    val defaultTtsPath: String,
    /** 该协议下 ASR 的默认端点路径（空 = 该协议不支持 ASR）。 */
    val defaultAsrPath: String,
    /** 该协议下 TTS 的默认基址。 */
    val defaultTtsBaseUrl: String,
    /** 该协议下 ASR 的默认基址。 */
    val defaultAsrBaseUrl: String,
    /** 该协议下 TTS 的默认音频格式（各协议服务端容器支持不同：OpenAI 兼容 mp3 / MiMo wav）。 */
    val defaultTtsFormat: String = "mp3",
) {
    /**
     * OpenAI 兼容族：`/audio/speech`（JSON）+ `/audio/transcriptions`（multipart）。
     * 覆盖 OpenAI、硅基流动、Groq、Mistral、自建 whisper.cpp / vLLM。
     */
    OpenAICompat(
        label = "OpenAI 兼容",
        defaultTtsPath = "/audio/speech",
        defaultAsrPath = "/audio/transcriptions",
        defaultTtsBaseUrl = "https://api.openai.com/v1",
        defaultAsrBaseUrl = "https://api.openai.com/v1",
    ),

    /**
     * 小米 MiMo：两方向都走 **chat/completions**，音频以 base64 data URL 塞进多模态 content。
     *
     * ASR 与 OpenAI 兼容的实质差异（不是换个路径就行的）：
     * - 载体：JSON + base64，**不是 multipart**；
     * - 音频位置：`messages[0].content[].input_audio.data`；
     * - 语种：`asr_options.language`（顶层），取值 `auto` / `zh` / `en`；
     * - 仅支持 **wav / mp3**，且 Base64 后 ≤ 10MB。
     *
     * TTS（2026-11-04 官方文档确认，`mimo-v2.5-tts` 系）：同一条 chat/completions——
     * 请求 = `messages[0](role=user)=待合成文本` + `audio: {format, voice}`（voice 为预置
     * 音色：mimo_default / Mia / Chloe / Milo / Dean…，留空省略键走服务端默认）；
     * 响应 = `choices[0].message.audio.data`（base64 WAV，**JSON 不是二进制直返**）；
     * 非流式容器只支持 **wav**（pcm16 是流式拼接用），故 [defaultTtsFormat] = wav。
     */
    MiMo(
        label = "小米 MiMo",
        defaultTtsPath = "/chat/completions",
        defaultAsrPath = "/chat/completions",
        defaultTtsBaseUrl = "https://api.xiaomimimo.com/v1",
        defaultAsrBaseUrl = "https://api.xiaomimimo.com/v1",
        defaultTtsFormat = "wav",
    ),
    ;

    /** 该协议是否可用于指定方向。 */
    fun supports(kind: VoiceKind): Boolean = when (kind) {
        VoiceKind.TTS -> defaultTtsPath.isNotBlank()
        VoiceKind.ASR -> defaultAsrPath.isNotBlank()
    }

    /** 按方向取默认路径。 */
    fun defaultPath(kind: VoiceKind): String = when (kind) {
        VoiceKind.TTS -> defaultTtsPath
        VoiceKind.ASR -> defaultAsrPath
    }

    /** 按方向取默认基址。 */
    fun defaultBaseUrl(kind: VoiceKind): String = when (kind) {
        VoiceKind.TTS -> defaultTtsBaseUrl.ifBlank { defaultAsrBaseUrl }
        VoiceKind.ASR -> defaultAsrBaseUrl.ifBlank { defaultTtsBaseUrl }
    }

    companion object {
        /** 新配置的默认协议（保持既有行为，不让老用户感到突变）。 */
        val DEFAULT = OpenAICompat
    }
}
