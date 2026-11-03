package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.VoiceProtocol

/**
 * 语音合成客户端（TTS，实现在 core:network；`design/功能/语音服务/方案.md` D2/D3）。
 *
 * **只走云端 HTTP**：不自带本地引擎，用户自部署也走同一入口（填自己的 baseUrl 即可）。
 * 当前覆盖两族：**OpenAI 兼容** `/v1/audio/speech`（含硅基流动这类参数超集）与
 * **MiMo** chat/completions（`audio` 键 + JSON base64 响应，2026-11-04 官方文档确认）。
 *
 * 返回**音频字节**而非文件：载体在现实中至少六种（二进制直返 / JSON base64 / JSON hex / SSE 分片 /
 * NDJSON 逐行 / 裸 PCM 需补头），统一成「字节」后播放层只认一种东西。
 *
 * 失败抛**可读异常**（HTTP 非 2xx / 缺音频字段 / 解码失败）——调用方 runCatching 接住转提示文本，
 * 契约与 [ImageGenerationRepository] / [EmbeddingRepository] 一致。
 */
interface TtsRepository {

    /**
     * 合成一段文本为音频字节。
     *
     * - [protocol]：协议族（决定报文形态与响应载体：OpenAI 兼容 = 四键 JSON 直返二进制；
     *   MiMo = chat/completions + `audio` 键，回 JSON base64）。
     * - [voice]：音色标识（各家不同，如 `alex` / `alloy` / `mimo_default`），空串表示用服务端默认。
     * - [text]：待合成文本。⚠ **上游有长度上限**（OpenAI 硬上限 4096 字符、硅基流动 128000），
     *   长文必须由调用方分段，本层**不做截断**（静默截断会丢内容且用户无从知晓）。
     * - [responseFormat]：期望音频容器格式，默认 mp3（MiMo 为 wav）；兼容层对枚举容忍度不一，故由调用方决定。
     */
    suspend fun synthesize(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        responseFormat: String = "mp3",
        protocol: VoiceProtocol = VoiceProtocol.OpenAICompat,
    ): ByteArray
}
