package com.mine.mio.feature.datadetails

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.domain.repository.OrphanCategoryReport
import com.mine.mio.core.domain.repository.OrphanCleanResult
import com.mine.mio.core.domain.repository.OrphanScanReport
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.model.AssistantUsage
import com.mine.mio.core.model.StorageStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

// 数据详情主页 Compose 布局冒烟：只验证整棵树能否被测量，覆盖 loading / 空态 / 有数据与残留清理异常回显分支
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DataDetailsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(viewModel: DataDetailsViewModel) {
        // VM 必须在 setContent 之前建好，否则随重组重建丢状态
        compose.setContent {
            MioTheme {
                DataDetailsScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onAssistantUsageClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 加载态：转圈占位
    @Test
    fun `数据详情页加载态能完成布局`() {
        content(loadingDataDetailsViewModel())
    }

    // 空数据：全零 ⇒ 浅灰空环 + 0 计数
    @Test
    fun `数据详情页空态能完成布局`() {
        content(layoutDataDetailsViewModel())
    }

    // 有数据：三段圆环 + 助手用量入口行
    @Test
    fun `数据详情页有数据能完成布局`() {
        content(
            layoutDataDetailsViewModel(
                stats = StorageStats(
                    textBytes = 1024L,
                    textCharCount = 1L,
                    imageBytes = 2048L,
                    imageCount = 1,
                    documentBytes = 4096L,
                    documentCount = 1,
                    assistantUsages = listOf(
                        AssistantUsage(
                            assistantId = "a1",
                            assistantName = "测试助手",
                            assistantAvatar = "",
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun `孤儿扫描与清理失败向用户显式回显错误并保留原扫描报告`() {
        val sampleReport = OrphanScanReport(
            categories = listOf(OrphanCategoryReport(OrphanCategory.SESSION_LOGS, 3, 4096L)),
        )
        var failScan = true
        val cleaner = object : StorageCleanerRepository {
            override suspend fun scanOrphans(): OrphanScanReport {
                if (failScan) error("连接超时")
                return sampleReport
            }
            override suspend fun cleanOrphans(categories: Set<OrphanCategory>): OrphanCleanResult {
                error("磁盘拒绝写入")
            }
        }
        val vm = DataDetailsViewModel(LayoutStorageStatsRepository(), cleaner)
        shadowOf(Looper.getMainLooper()).idle()
        content(vm)

        // 1. 扫描失败显式展示错误文案，不静默回退为「未扫描」
        vm.scanOrphans()
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        assertNotNull(vm.uiState.value.cleanupError)
        compose.onNodeWithText("扫描失败，请重试：连接超时").performScrollTo().assertIsDisplayed()

        // 2. 扫描成功后，清理失败应保留原有 scanReport 并展示清理失败原因
        failScan = false
        vm.scanOrphans()
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        assertEquals(sampleReport, vm.uiState.value.scanReport)

        vm.cleanOrphans()
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        assertEquals("清理失败时应保留原扫描报告供重试", sampleReport, vm.uiState.value.scanReport)
        compose.onNodeWithText("清理失败，请重试：磁盘拒绝写入").performScrollTo().assertIsDisplayed()
    }
}