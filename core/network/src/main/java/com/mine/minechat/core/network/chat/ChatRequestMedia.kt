package com.mine.minechat.core.network.chat

import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.Modality
import com.mine.minechat.core.model.PromptVideo
import com.mine.minechat.core.model.VideoInputFormat
import java.io.File
import java.io.DataInputStream
import java.io.IOException
import java.util.Base64

// 以整个请求计算原始 MP4 总量，给 Base64 和文本留出余量。
private const val MaxInlineVideoBytes = 4 * 1024 * 1024

internal fun ChatStreamRequest.withImageCapability(): ChatStreamRequest {
    if (inputModalities == null || Modality.IMAGE in inputModalities.orEmpty()) return this
    return copy(messages = messages.map { message ->
        if (message.images.isEmpty()) message
        else message.copy(
            images = emptyList(),
            texts = message.texts + message.images.map { "[图片附件: 当前模型未启用图片输入]" },
        )
    })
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
