package com.mine.mio.feature.datadetails

import com.mine.mio.core.domain.repository.OrphanCleanResult
import com.mine.mio.core.domain.repository.OrphanScanReport
import com.mine.mio.core.model.StorageStats

data class OrphanCleanupFailure(
    val isClean: Boolean,
    val detail: String? = null,
)

// 数据详情主页状态：占用快照 + 手动孤儿扫描与清理状态。
data class DataDetailsUiState(
    val loading: Boolean = true,
    val stats: StorageStats = StorageStats(),
    val scanning: Boolean = false,
    val cleaning: Boolean = false,
    val scanReport: OrphanScanReport? = null,
    val lastCleanResult: OrphanCleanResult? = null,
    val cleanupError: OrphanCleanupFailure? = null,
)

internal fun formatBytes(bytes: Long): String =
    com.mine.mio.core.designsystem.format.formatByteSize(bytes)
