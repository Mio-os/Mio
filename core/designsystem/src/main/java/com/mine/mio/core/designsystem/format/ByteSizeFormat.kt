package com.mine.mio.core.designsystem.format

import java.util.Locale

// 统一字节数格式化（B / KB / MB / GB），供数据详情、备份、工作区、抓包与文件浏览器共用。
fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024.0 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    val rounded = Math.round(value * 10.0) / 10.0
    val number = if (rounded == rounded.toLong().toDouble()) {
        rounded.toLong().toString()
    } else {
        String.format(Locale.US, "%.1f", rounded)
    }
    return "$number ${units[index]}"
}
