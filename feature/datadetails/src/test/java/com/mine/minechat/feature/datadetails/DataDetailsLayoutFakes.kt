package com.mine.minechat.feature.datadetails

import android.os.Looper
import com.mine.minechat.core.domain.repository.StorageStatsRepository
import com.mine.minechat.core.model.StorageStats
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.robolectric.Shadows.shadowOf

// 布局冒烟测试的最小 fake 依赖集：用 fake 仓库造 VM，绕开 Koin / mockk / 数据库

// 立即返回给定快照的仓库（默认全零空态）
internal class LayoutStorageStatsRepository(
    private val stats: StorageStats = StorageStats(),
) : StorageStatsRepository {
    override fun observeStats() = flowOf(stats)
}

// 永不返回的仓库：让 VM 停在 loading 分支
internal fun pendingStatsRepository(): StorageStatsRepository = object : StorageStatsRepository {
    override fun observeStats() = flow<StorageStats> { awaitCancellation() }
}

// 造一个已载入数据的 VM（构造返回时即非 loading，首帧渲染主体布局）
internal fun layoutDataDetailsViewModel(
    stats: StorageStats = StorageStats(),
): DataDetailsViewModel =
    DataDetailsViewModel(LayoutStorageStatsRepository(stats))
        .also { shadowOf(Looper.getMainLooper()).idle() }

// 同上，但停在 loading 分支
internal fun loadingDataDetailsViewModel(): DataDetailsViewModel =
    DataDetailsViewModel(pendingStatsRepository())
        .also { shadowOf(Looper.getMainLooper()).idle() }

// 已载入助手占用列表的 VM（默认空列表走空态）
internal fun layoutAssistantUsageViewModel(
    stats: StorageStats = StorageStats(),
): AssistantUsageViewModel =
    AssistantUsageViewModel(LayoutStorageStatsRepository(stats))
        .also { shadowOf(Looper.getMainLooper()).idle() }