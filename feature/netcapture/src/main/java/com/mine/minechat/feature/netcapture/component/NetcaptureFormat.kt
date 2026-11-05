package com.mine.minechat.feature.netcapture.component

import com.mine.minechat.core.model.NetworkLogEntry
import java.util.Locale

// 抓包页展示用格式化纯函数：体积递进格式化、Content-Type 取值、二进制类型判断
internal fun formatByteSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

// 响应头里的 Content-Type（大小写不敏感）；没有则 null
internal fun responseContentType(entry: NetworkLogEntry): String? =
    entry.responseHeaders.entries
        .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
        ?.value

// 二进制响应判断（只用于文案；采集侧是否跳过由 core:network 决定）
internal fun looksBinaryType(contentType: String?): Boolean {
    val mime = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
    return mime.startsWith("image/") || mime.startsWith("audio/") || mime.startsWith("video/") ||
        mime == "application/octet-stream" || mime == "application/pdf" || mime.startsWith("font/")
}