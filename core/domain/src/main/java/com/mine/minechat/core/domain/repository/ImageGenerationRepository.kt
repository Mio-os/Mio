package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider

/**
 * 图片生成客户端（OpenAI 兼容 POST {base}/images/generations，实现在 core:network；
 * `design/功能/图片生成/方案.md` D3/D9）。
 *
 * 请求体恒两键 {model, prompt}（最小请求 = 最大兼容，不发 size/n/response_format）；
 * [modelName] = 请求体 model 字段（wire id，如 "Kwai-Kolors/Kolors"）。
 * 返回**图片字节**：b64 载体直解码、url 载体经同一 client 下载（远端签名 URL 有时效，拿到字节才算成功，D7）。
 * HTTP / 解析 / 下载失败抛**可读异常**——工具层 runCatching 接住转 ❌ 文本（[EmbeddingRepository] 同款契约）。
 */
interface ImageGenerationRepository {
    suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray
}
