package com.mine.minechat.core.network.voice

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64

/**
 * 小米 MiMo ASR 协议（`POST {base}/chat/completions`）。
 *
 * ## 与 OpenAI 兼容 ASR 的实质差异（不是换路径就行的）
 *
 * | 项 | OpenAI 兼容 | 小米 MiMo |
 * |---|---|---|
 * | 端点 | `/audio/transcriptions` | `/chat/completions` |
 * | 载体 | multipart 文件 | **JSON + base64 data URL** |
 * | 音频位置 | `file` 分片 | `messages[0].content[].input_audio.data` |
 * | 语种 | 顶层 `language` | `asr_options.language`（`auto`/`zh`/`en`） |
 * | 格式 | 多种 | **仅 wav / mp3** |
 * | 体积 | 50MB | **Base64 后 ≤ 10MB** |
 *
 * 故它是独立协议族，不能靠「把 path 改成 /chat/completions」复用 OpenAI 兼容实现。
 *
 * ## 响应形态
 *
 * 与 chat 补全一致：`choices[0].message.content` 是识别文本。
 * 本实现**兼容两种泳道**（`content` 为字符串 / 为内容块数组），因为同类网关
 * 对多模态响应的包装习惯不一，做一次形状嗅探比猜错后 500 好。
 */
internal object XiaomiMiMoAsr {

    /** Base64 后的体积上限（官方：10MB）。 */
    const val MAX_BASE64_BYTES = 10 * 1024 * 1024

    /**
     * 支持的音频容器 → MIME。
     *
     * 官方仅 wav / mp3。**在入口就拒绝**而不是发出去让对方 400：
     * 报错要能在本地就说清「这个格式小米不支持」，而不是让用户猜。
     */
    private fun mimeOf(fileName: String): String? =
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            else -> null
        }

    /**
     * 构造请求体。
     *
     * @throws IllegalArgumentException 格式不支持 / Base64 后超限（都是**用户可修正**的问题，
     * 应在本地给出明确文案，而不是把请求发出去等 400）。
     */
    fun buildBody(
        model: String,
        audio: ByteArray,
        fileName: String,
        /** `auto` / `zh` / `en`；空串 = 不传（服务端自动检测）。 */
        language: String,
    ): JsonObject {
        // 用户可修正的输入问题 ⇒ IllegalArgumentException（require / 显式 throw），
        // 与「服务端返回错误」区分开：前者是调用方传错了，后者是远端拒绝了。
        val mime = requireNotNull(mimeOf(fileName)) {
            "小米 MiMo 仅支持 wav / mp3 音频（当前：${fileName.substringAfterLast('.', "无扩展名")}）"
        }

        val base64 = Base64.getEncoder().encodeToString(audio)
        if (base64.length > MAX_BASE64_BYTES) {
            val mb = base64.length / 1024.0 / 1024.0
            throw IllegalArgumentException(
                "音频过大：Base64 后 ${"%.1f".format(mb)}MB，小米 MiMo 上限 10MB（请缩短录音或降低采样率）",
            )
        }

        return buildJsonObject {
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
                                                buildJsonObject {
                                                    // data URL 形态：data:{MIME};base64,{...}
                                                    put("data", "data:$mime;base64,$base64")
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            // 显式非流式：本层返回整段文本，不该拿到 SSE 流（否则解析会拿到半截）
            put("stream", false)
            // 语种走 asr_options（不是顶层 language）；不传则由服务端自动判定
            if (language.isNotBlank()) {
                put("asr_options", buildJsonObject { put("language", language) })
            }
        }
    }

    /**
     * 从响应里取识别文本（纯函数，可测）。
     *
     * 支持两种形状：
     * 1. `choices[0].message.content` 为**字符串**（标准 chat 补全）；
     * 2. 为**内容块数组** `[{type:"text", text:"..."}]`（多模态包装）。
     *
     * 取不到就返回空串——「没识别出内容」不是错误，调用方按空处理即可
     * （与 OpenAI 兼容实现的口径一致）。
     */
    fun parseText(response: JsonObject): String {
        val content = response["choices"]
            ?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")
            ?.jsonObject?.get("content")
            ?: return ""

        // 形状 1：纯字符串
        (content as? JsonPrimitive)?.contentOrNull?.let { return it.trim() }

        // 形状 2：内容块数组，把所有 text 块拼起来
        val blocks = runCatching { content.jsonArray }.getOrNull() ?: return ""
        return blocks.mapNotNull { block ->
            block.jsonObject["text"]?.jsonPrimitive?.contentOrNull
        }.joinToString("").trim()
    }
}
