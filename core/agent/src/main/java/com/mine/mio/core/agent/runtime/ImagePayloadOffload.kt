package com.mine.mio.core.agent.runtime

import com.mine.mio.core.model.PromptMessage

// 多模态图片超限错误识别与最老图片卸载（P1-2 防线 ③）：
// 命中图片数量/像素/体积超限错误时，将最老含图消息的图片清空并附占位提示，供单次无损重试（不消耗瞬态网络重试次数）。
internal const val OFFLOADED_IMAGE_PLACEHOLDER = "[旧图片已卸载以释放多模态额度]"

private val IMAGE_LIMIT_PATTERNS = listOf(
    "too many images",
    "maximum number of images",
    "image count",
    "image size",
    "image exceeds",
    "images exceed",
    "exceeds the maximum image",
    "multimodal payload",
    "request payload size exceeds",
)

internal fun isImagePayloadLimitError(message: String?): Boolean {
    val lower = message?.lowercase()?.trim().orEmpty()
    if (lower.isEmpty()) return false
    return IMAGE_LIMIT_PATTERNS.any { it in lower }
}

// 卸载最老的一批历史图片（最多卸载一半含图消息，至少 1 条；优先保留最新一条含图消息，除非只有 1 条含图）。
// 返回 null 表示消息表中没有任何可卸载图片。
internal fun offloadOldestImages(messages: List<PromptMessage>): List<PromptMessage>? {
    val imageIndices = messages.mapIndexedNotNull { idx, msg -> idx.takeIf { msg.images.isNotEmpty() } }
    if (imageIndices.isEmpty()) return null
    val dropCount = if (imageIndices.size == 1) 1 else (imageIndices.size / 2).coerceAtLeast(1)
    val toOffload = imageIndices.take(dropCount).toSet()
    return messages.mapIndexed { idx, msg ->
        if (idx !in toOffload) msg
        else {
            val nextTexts = if (msg.texts.any { OFFLOADED_IMAGE_PLACEHOLDER in it }) {
                msg.texts
            } else {
                msg.texts + OFFLOADED_IMAGE_PLACEHOLDER
            }
            msg.copy(images = emptyList(), texts = nextTexts)
        }
    }
}
