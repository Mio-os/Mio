package com.mine.minechat.feature.netcapture.component

import com.mine.minechat.core.model.NetworkLogEntry
import java.util.Locale

/**
 * 抓包页展示用格式化（纯函数）：
 *  - 体积按 B / KB / MB 递进（响应体字节数由采集端如实计数，截断后仍继续算）；
 *  - 响应头 Content-Type 大小写不敏感取值（OkHttp 发来的是 `Content-Type`，网关也可能写别的壳）。
 */
internal fun formatByteSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

/** 响应头里的 Content-Type（大小写不敏感）；没有则 null。 */
internal fun responseContentType(entry: NetworkLogEntry): String? =
    entry.responseHeaders.entries
        .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
        ?.value

/** 二进制响应判断（只用于**文案**：采集侧是否跳过由 core:network 的 isTextualContentType 决定）。 */
internal fun looksBinaryType(contentType: String?): Boolean {
    val mime = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
    return mime.startsWith("image/") || mime.startsWith("audio/") || mime.startsWith("video/") ||
        mime == "application/octet-stream" || mime == "application/pdf" || mime.startsWith("font/")
}