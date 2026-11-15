package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.domain.attachment.ImageBytes

// 图片生成客户端：OpenAI 兼容 /images/generations，返回图片字节；失败抛可读异常（实现在 core:network）
interface ImageGenerationRepository {
    suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray
    suspend fun <T> consume(
        provider: Provider, modelName: String, prompt: String, deliver: suspend (ImageBytes) -> T,
    ): T {
        val bytes = generate(provider, modelName, prompt)
        return deliver(ImageBytes { it.write(bytes) })
    }
}
