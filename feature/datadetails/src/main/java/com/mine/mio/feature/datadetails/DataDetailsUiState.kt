package com.mine.mio.feature.datadetails

import com.mine.mio.core.domain.repository.OrphanCleanResult
import com.mine.mio.core.domain.repository.OrphanScanReport
import com.mine.mio.core.model.StorageStats

// 数据详情主页状态：占用快照 + 手动孤儿扫描与清理状态。
data class DataDetailsUiState(
    val loading: Boolean = true,
    val stats: StorageStats = StorageStats(),
    val scanning: Boolean = false,
    val cleaning: Boolean = false,
    val scanReport: OrphanScanReport? = null,
    val lastCleanResult: OrphanCleanResult? = null,
)

// 字节 → 人类可读（B / KB / MB / GB，最多一位小数）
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
