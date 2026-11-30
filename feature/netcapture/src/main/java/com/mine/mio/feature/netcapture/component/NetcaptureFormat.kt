package com.mine.mio.feature.netcapture.component

import com.mine.mio.core.model.NetworkLogEntry
import java.util.Locale

internal fun formatByteSize(bytes: Long): String =
    com.mine.mio.core.designsystem.format.formatByteSize(bytes)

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