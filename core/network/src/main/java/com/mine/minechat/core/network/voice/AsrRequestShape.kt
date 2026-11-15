package com.mine.minechat.core.network.voice

import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.core.network.codec.request.JsonBody
import com.mine.minechat.core.network.codec.request.MultipartForm
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.RequestBody
import java.util.Base64

// ASR 请求的声明式描述：只声明「音频放哪、语种放哪、用什么载体」，拼装交给 codec/request 积木；
// 描述一次 HTTP 上传；响应既可整段返回，也可通过同一次请求的 SSE 返回。
internal sealed interface AsrRequestShape {

    // 该协议的端点路径
    val path: String

    // 该协议的非流式整包请求体（流式协议不实现本接口）
    fun body(
        model: String,
        audio: ByteArray,
        fileName: String,
        language: String,
        prompt: String,
    ): RequestBody

    // multipart 文件上传（OpenAI / Groq / Mistral / 自建 whisper.cpp）：file 分片 + model + 可选 language/prompt
    data class MultipartFile(
        override val path: String = "/audio/transcriptions",
    ) : AsrRequestShape {
        override fun body(
            model: String,
            audio: ByteArray,
            fileName: String,
            language: String,
            prompt: String,
        ): RequestBody = MultipartForm.build(
            buildList {
                add(MultipartForm.file("file", audio, fileName))
                add(MultipartForm.text("model", model))
                // 空值不放：language:"" 在不同兼容层处理不一
                if (language.isNotBlank()) add(MultipartForm.text("language", language))
                if (prompt.isNotBlank()) add(MultipartForm.text("prompt", prompt))
            },
        )
    }

    // JSON + base64 data URL 塞进多模态 content（小米 MiMo）；该协议不吃 prompt，签名收下但忽略
    data class MultimodalBase64(
        override val path: String = "/chat/completions",
        val audioRule: AudioRule = AudioRule(listOf("wav", "mp3"), 10 * 1024 * 1024),
    ) : AsrRequestShape {
        override fun body(
            model: String,
            audio: ByteArray,
            fileName: String,
            language: String,
            prompt: String,
        ): RequestBody {
            val mime = audioRule.requireMime(fileName)

            val base64 = Base64.getEncoder().encodeToString(audio)
            audioRule.requireWithinLimit(base64.length)

            val payload = buildJsonObject {
                put("model", model)
                put(
                    "messages",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put(
                                    "content",
                                    buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put("type", "input_audio")
                                                put(
                                                    "input_audio",
                                                    buildJsonObject { put("data", "data:$mime;base64,$base64") },
                                                )
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
                // 显式非流式：本层返回整段文本，拿到 SSE 会解析成半截
                put("stream", false)
                if (language.isNotBlank()) {
                    put("asr_options", buildJsonObject { put("language", language) })
                }
            }
            return JsonBody.of(payload)
        }
    }

    companion object {
        // 协议族 → 请求形态，全项目唯一协议实现表；返回 null = 不适用一次性 HTTP 形态
        fun of(protocol: VoiceProtocol): AsrRequestShape? = when (protocol) {
            VoiceProtocol.OpenAICompat -> MultipartFile()
            VoiceProtocol.MiMo -> MultimodalBase64()
            VoiceProtocol.DeepSeek -> DeepSeekAsrFile
            VoiceProtocol.Qwen -> MultimodalBase64(audioRule = AudioRule(listOf("wav", "mp3"), 10_000_000))
            VoiceProtocol.Doubao -> DoubaoAsrFile
            VoiceProtocol.StepFun -> StepFunAsrFile
            else -> null
        }
    }
}

// 音频准入规则（格式白名单 + 编码后体积上限），在本地就拒、报可读错误
internal data class AudioRule(
    // 接受的扩展名（小写）
    val allowed: List<String>,
    // Base64 编码后的字节上限
    val maxBase64Bytes: Int = Int.MAX_VALUE,
) {
    // 扩展名 → MIME；不在白名单则抛 IllegalArgumentException
    fun requireMime(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        require(ext in allowed) {
            "该协议仅支持 ${allowed.joinToString(" / ")} 音频（当前：${ext.ifBlank { "无扩展名" }}）"
        }
        return when (ext) {
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            else -> "application/octet-stream"
        }
    }

    // 体积校验（传 base64 后长度）
    fun requireWithinLimit(base64Length: Int) {
        if (base64Length <= maxBase64Bytes) return
        val mb = base64Length / 1024.0 / 1024.0
        val limitMb = maxBase64Bytes / 1024.0 / 1024.0
        throw IllegalArgumentException(
            "音频过大：Base64 后 ${"%.1f".format(mb)}MB，该协议上限 ${"%.0f".format(limitMb)}MB",
        )
    }
}
