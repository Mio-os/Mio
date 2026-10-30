package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.VoiceProtocol

/**
 * 语音识别客户端（ASR，实现在 core:network；`design/功能/语音服务/方案.md`）。
 *
 * **只走云端 HTTP**：不做任何本地模型。覆盖 OpenAI 兼容 `POST {base}/audio/transcriptions`
 * —— 硅基流动（SenseVoice）、Groq、Mistral、以及自建 whisper.cpp / faster-whisper 全适用。
 *
 * ## 为什么入参是字节而不是文件
 *
 * 录音在上层（`AudioRecord` 或用户选的文件），本层只管「把这段音频发出去」。传 [ByteArray]
 * 让调用方无需关心临时文件生命周期，也避免本层碰文件系统。
 *
 * ## 为什么返回纯文本而不是带时间戳的结构
 *
 * 场景是「说一句话 → 变成输入框里的字」。时间戳/分段时间戳（`verbose_json`）只有做字幕
 * 或对齐高亮才用得上，而现在没有那个消费方。真需要时加一个方法，不要预先在返回类型里
 * 塞一堆用不上的字段。
 */
interface AsrRepository {

    /**
     * 把一段音频转成文字。
     *
     * @param audio 音频字节（mp3 / wav / m4a / webm / ogg 等，由各服务端按容器嗅探；
     *   **wav 最稳**——多数兼容层对浏览器录的 webm 支持不全）。
     * @param fileName 文件名，**一定要带正确扩展名**：OpenAI 兼容接口靠它判格式，
     *   传 `audio` 不带扩展名时部分服务直接 400。
     * @param language 语种提示（ISO-639-1，如 `zh`）。空串 = 不传该字段（让服务端自动判定）。
     *   指定语种能在中文场景明显降低「中英混杂误判」。
     * @param prompt 可选提示文本，引导模型风格/术语（如角色名、专有名词）。
     *   ⚠ `gpt-4o-transcribe-diarize` 不支持该字段，传了会 400。**当前小米 MiMo 协议忽略此参数**
     *   （它的报文里没有对应位置）。
     * @param protocol 协议族：决定请求体形态与音频载体（multipart vs base64 JSON）。
     *   见 [com.mine.minechat.core.model.VoiceProtocol]——只改 path 不改报文必 400。
     * @return 识别出的纯文本（已 trim；无语音时返回空串而非 null——"没听到"不是错误）。
     */
    suspend fun transcribe(
        provider: Provider,
        modelName: String,
        audio: ByteArray,
        fileName: String = "audio.wav",
        language: String = "",
        prompt: String = "",
        protocol: VoiceProtocol = VoiceProtocol.OpenAICompat,
    ): String
}
