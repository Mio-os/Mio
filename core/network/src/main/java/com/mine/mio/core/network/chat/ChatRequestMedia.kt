package com.mine.mio.core.network.chat

import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.PromptVideo
import com.mine.mio.core.model.VideoInputFormat
import java.io.File
import java.io.DataInputStream
import java.io.IOException
import java.util.Base64

// 以整个请求计算原始 MP4 总量，给 Base64 和文本留出余量。
private const val MaxInlineVideoBytes = 4 * 1024 * 1024
// 单次请求最多保留的历史非当前轮图片数量（对齐 docs/specs/agent-limits.md，防长循环视觉 Token 爆炸）。
internal const val MAX_HISTORICAL_IMAGES = 6
private const val EVICTED_IMAGE_PLACEHOLDER = "[历史图片已卸载：如需查看请重新截屏或读取原文件]"

internal fun ChatStreamRequest.withImageCapability(): ChatStreamRequest {
    if (inputModalities != null && Modality.IMAGE !in inputModalities.orEmpty()) {
        return copy(messages = messages.map { message ->
            if (message.images.isEmpty()) message
            else message.copy(
                images = emptyList(),
                texts = message.texts + message.images.map { "[图片附件: 当前模型未启用图片输入]" },
            )
        })
    }
    return copy(messages = messages.evictHistoricalImages(MAX_HISTORICAL_IMAGES))
}

internal fun List<com.mine.mio.core.model.PromptMessage>.evictHistoricalImages(
    maxHistorical: Int = MAX_HISTORICAL_IMAGES,
): List<com.mine.mio.core.model.PromptMessage> {
    val lastUserIdx = indexOfLast { it.role == "user" }
    val historicalTotal = withIndex().sumOf { (idx, m) -> if (idx == lastUserIdx) 0 else m.images.size }
    if (historicalTotal <= maxHistorical) return this
    var keepBudget = maxHistorical
    val mutable = toMutableList()
    for (idx in mutable.lastIndex downTo 0) {
        if (idx == lastUserIdx || mutable[idx].images.isEmpty()) continue
        val imgs = mutable[idx].images
        if (keepBudget >= imgs.size) {
            keepBudget -= imgs.size
            continue
        }
        val dropCount = imgs.size - keepBudget
        val kept = imgs.drop(dropCount)
        keepBudget = 0
        mutable[idx] = mutable[idx].copy(
            images = kept,
            texts = mutable[idx].texts + List(dropCount) { EVICTED_IMAGE_PLACEHOLDER },
        )
    }
    return mutable
}

internal fun ChatStreamRequest.encodeVideos(format: VideoInputFormat): Map<Int, List<String>> {
    if (videoInputFormat != format) return emptyMap()
    var remaining = MaxInlineVideoBytes
    val result = mutableMapOf<Int, List<String>>()
    // 先给最新用户轮留预算；每轮内保留附件顺序。
    for (index in messages.indices.reversed()) {
        val message = messages[index]
        if (message.role != "user") continue
        val encoded = message.videos.mapNotNull { video ->
            val bytes = readVideo(video, remaining) ?: return@mapNotNull null
            remaining -= bytes.size
            Base64.getEncoder().encodeToString(bytes)
        }
        if (encoded.isNotEmpty()) result[index] = encoded
    }
    return result
}

private fun readVideo(video: PromptVideo, remaining: Int): ByteArray? {
    if (video.mime != "video/mp4" || remaining <= 0) return null
    val file = AttachmentPaths.localPathOf(video.url)?.let(::File) ?: return null
    if (!file.isFile || file.length() !in 1L..remaining.toLong()) return null
    return try {
        val bytes = ByteArray(file.length().toInt().coerceAtMost(remaining))
        DataInputStream(file.inputStream()).use { input ->
            input.readFully(bytes)
            bytes.takeIf { input.read() == -1 }
        }
    } catch (_: IOException) {
        null
    }
}
