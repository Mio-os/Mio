package com.mine.minechat.core.network.voice

import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.core.network.codec.request.JsonBody
import com.mine.minechat.core.network.codec.request.MultipartForm
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.RequestBody
import java.util.Base64

/**
 * ASR 请求的**声明式描述**：只回答「音频放哪、语种放哪、用什么载体」，不自己拼报文。
 *
 * ## 为什么要这一层（而非每家一个手写实现）
 *
 * 上一版给小米写了独立的 `XiaomiMiMoAsr` object，`AsrRepositoryImpl` 里
 * `when (protocol)` 多一支——**每加一家就多一个 object + 多一支分支**，线性膨胀。
 * 那只是把 `if (provider.type)` 换成 `when (protocol)`，是「一厂商一条 if」的老路。
 *
 * 现在：协议**声明位置**，拼装交给共用积木（[MultipartForm] / [JsonBody]）。
 * 加一家落在这些载体里的服务 = 加一份 ~20 行声明（见 [of]），**不写新实现**。
 *
 * ## 与「配置地狱」的边界
 *
 * 声明**只在代码里写，不暴露成用户配置**。这些位置是协议语义，让用户填
 * `messages[0].content[0].input_audio.data` 只会产出无效组合。用户只选协议族，
 * 差异由 [of] 这张表固定。
 *
 * ## 落不进这两种载体的怎么办
 *
 * 火山 WebSocket 流、阿里「上传拿 URL + 提交任务 + 轮询」——音频根本不在一次 HTTP 请求里，
 * **仍要独立实现**。那不是抽象失败，是真的不同。本层只覆盖「一次 HTTP 请求取回结果」。
 */
internal sealed interface AsrRequestShape {

    /** 该协议的端点路径。 */
    val path: String

    /**
     * 该协议是否接受【非流式整包】音频。
     *
     * 小米要求音频先转 base64 再进 JSON；OpenAI 兼容直接 multipart 传二进制。
     * 两者都不吃流式——流式协议（火山/阿里）**不在本接口覆盖范围**，
     * 故 `AsrRequestShape.of` 对它们返回 null，调用侧据此给出「该协议暂不支持」的可读错误。
     */
    fun body(
        model: String,
        audio: ByteArray,
        fileName: String,
        language: String,
        prompt: String,
    ): RequestBody

    /**
     * **multipart 文件上传**（OpenAI / Groq / Mistral / 自建 whisper.cpp）：
     * `file` 分片 + `model` + 可选 `language` / `prompt`。
     */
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
                // 空值不放：`language:""` 在不同兼容层处理不一（有的 400 / 有的忽略）
                if (language.isNotBlank()) add(MultipartForm.text("language", language))
                if (prompt.isNotBlank()) add(MultipartForm.text("prompt", prompt))
            },
        )
    }

    /**
     * **JSON + base64 data URL 塞进多模态 content**（小米 MiMo）：
     * 音频在 `messages[0].content[].input_audio.data`，语种在 `asr_options.language`。
     *
     * ⚠ 该协议**不吃 `prompt`**（报文里没有对应位置），故签名收下但忽略——
     * 让形状层统一、调用侧不必按协议写分支。
     */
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
        /**
         * 协议族 → 请求形态。**全项目唯一的协议实现表**：加一家只改这里。
         *
         * 返回 null = 该协议不适用于「一次性 HTTP 取结果」形态（流式/异步任务类），
         * 调用侧给可读错误而不是静默发一个错报文。
         */
        fun of(protocol: VoiceProtocol): AsrRequestShape? = when (protocol) {
            VoiceProtocol.OpenAICompat -> MultipartFile()
            VoiceProtocol.XiaomiMiMo -> MultimodalBase64()
        }
    }
}

/**
 * 音频准入规则（格式白名单 + 编码后体积上限）。
 *
 * **在本地就拒**而不是发出去等 400：报错要能直说「这个格式/这个体积不行」，
 * 而不是让用户对着看不懂的远端错误猜。
 */
internal data class AudioRule(
    /** 接受的扩展名（小写）。 */
    val allowed: List<String>,
    /** Base64 编码后的字节上限。 */
    val maxBase64Bytes: Int = Int.MAX_VALUE,
) {
    /** 扩展名 → MIME；不在白名单则抛 [IllegalArgumentException]。 */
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

    /** 体积校验（传 base64 后长度）。 */
    fun requireWithinLimit(base64Length: Int) {
        if (base64Length <= maxBase64Bytes) return
        val mb = base64Length / 1024.0 / 1024.0
        val limitMb = maxBase64Bytes / 1024.0 / 1024.0
        throw IllegalArgumentException(
            "音频过大：Base64 后 ${"%.1f".format(mb)}MB，该协议上限 ${"%.0f".format(limitMb)}MB",
        )
    }
}
