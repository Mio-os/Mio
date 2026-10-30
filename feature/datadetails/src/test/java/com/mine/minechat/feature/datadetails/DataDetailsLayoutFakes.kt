package com.mine.minechat.feature.datadetails

import android.os.Looper
import com.mine.minechat.core.domain.repository.StorageStatsRepository
import com.mine.minechat.core.model.StorageStats
import kotlinx.coroutines.awaitCancellation
import org.robolectric.Shadows.shadowOf

/**
 * `feature:datadetails` 布局冒烟测试的**最小 fake 依赖集**。
 *
 * 为什么需要它：两个页面的主体（`DataDetailsScreenContent` / `AssistantUsageScreenContent`）
 * 都是 `private`，唯一入口是 `XxxScreen(viewModel = koinViewModel(), ...)`；纯 JVM/Compose
 * 测试里没有 Koin 容器。VM 是普通构造注入（`viewModel` 带默认值），所以显式传一个用 fake
 * 仓库造出来的 VM 就能完全绕开 Koin——不需要 startKoin、不需要 mockk、不需要数据库。
 *
 * [StorageStatsRepository] 只有一个 suspend 入口且无副作用：
 * - 正常 fake 返回给定的空快照（默认 `StorageStats()` = 全零 ⇒ 空态分支：浅灰空环 + 0 计数行）；
 * - 挂起的 fake（见 [pendingStatsRepository]）让 VM 的 `init` 协程停在 loading ⇒ 覆盖转圈分支。
 */

/** 立即返回 [stats] 的仓库（默认全零空快照）。 */
internal class LayoutStorageStatsRepository(
    private val stats: StorageStats = StorageStats(),
) : StorageStatsRepository {
    override suspend fun computeStats(): StorageStats = stats
}

/** 永不返回的仓库：VM 的 `init` 停在首次挂起点 ⇒ `uiState.loading` 保持 true（转圈分支）。 */
internal fun pendingStatsRepository(): StorageStatsRepository = object : StorageStatsRepository {
    override suspend fun computeStats(): StorageStats = awaitCancellation()
}

/**
 * 造一个已载入数据的 [DataDetailsViewModel]。
 *
 * Robolectric 的测试线程就是主线程 ⇒ `viewModelScope`（`Dispatchers.Main.immediate`）会**就地**
 * 跑完 `init` 里的 `computeStats()`（fake 无挂起点），状态在构造返回时已是 `loading = false`，
 * 首帧即渲染主体布局。`idle()` 只是兜住「调度器仍选择入队」的另一种实现，不算等待数据。
 */
internal fun layoutDataDetailsViewModel(
    stats: StorageStats = StorageStats(),
): DataDetailsViewModel =
    DataDetailsViewModel(LayoutStorageStatsRepository(stats))
        .also { shadowOf(Looper.getMainLooper()).idle() }

/** 同上，但 `computeStats()` 永不返回 ⇒ 页面停在 loading 分支。 */
internal fun loadingDataDetailsViewModel(): DataDetailsViewModel =
    DataDetailsViewModel(pendingStatsRepository())
        .also { shadowOf(Looper.getMainLooper()).idle() }

/** 已载入助手占用列表的 [AssistantUsageViewModel]（空列表 ⇒ 页面走「暂无助手」空态）。 */
internal fun layoutAssistantUsageViewModel(
    stats: StorageStats = StorageStats(),
): AssistantUsageViewModel =
    AssistantUsageViewModel(LayoutStorageStatsRepository(stats))
        .also { shadowOf(Looper.getMainLooper()).idle() }