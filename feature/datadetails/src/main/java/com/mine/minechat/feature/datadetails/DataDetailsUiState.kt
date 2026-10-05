package com.mine.minechat.feature.datadetails

import com.mine.minechat.core.model.StorageStats

/** 数据详情主页状态：进入页面时一次性计算，计算完保持静态（下次进入重算）。 */
data class DataDetailsUiState(
    val loading: Boolean = true,
    val stats: StorageStats = StorageStats(),
)

/** 字节 → 人类可读（B / KB / MB / GB，最多保留一位小数、整数不带小数点）。 */
internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "${trim1(kb)} KB"
    val mb = kb / 1024.0
    if (mb < 1024) return "${trim1(mb)} MB"
    return "${trim1(mb / 1024.0)} GB"
}

private fun trim1(value: Double): String {
    val v = Math.round(value * 10.0) / 10.0
    return if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
}