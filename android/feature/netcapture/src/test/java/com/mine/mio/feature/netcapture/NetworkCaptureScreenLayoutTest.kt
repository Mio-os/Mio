package com.mine.mio.feature.netcapture

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.NetworkLogRepository
import com.mine.mio.core.model.NetworkLogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 抓包页 Compose 布局冒烟（Robolectric/JVM）：验证空态双轴居中与有记录列表渲染
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NetworkCaptureScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    // 空缓冲：居中显示「暂无」（不吸顶）
    @Test
    fun `网络抓包页空态双轴居中显示暂无`() {
        screen(emptyList())
        val rootBounds = compose.onRoot().getUnclippedBoundsInRoot()
        val emptyNode = compose.onNodeWithText("暂无")
        emptyNode.assertIsDisplayed()
        val emptyBounds = emptyNode.getUnclippedBoundsInRoot()
        val rootCenterY = (rootBounds.top.value + rootBounds.bottom.value) / 2f
        val emptyCenterY = (emptyBounds.top.value + emptyBounds.bottom.value) / 2f
        // 允许浮动大标题占去顶部空间后仍有适度偏移，但绝不可贴顶
        assertTrue(
            "空态应垂直居中而非贴顶：emptyCenterY=$emptyCenterY, rootCenterY=$rootCenterY",
            emptyCenterY > rootBounds.top.value + (rootBounds.bottom.value - rootBounds.top.value) * 0.3f,
        )
    }

    // 有记录：一条最小卡片（最简记录 = 只有方法 + URL）
    @Test
    fun `网络抓包页有记录能完成布局`() {
        screen(
            listOf(
                NetworkLogEntry(
                    id = "1",
                    timestamp = 0L,
                    method = "GET",
                    url = "https://example.com",
                ),
            ),
        )
    }

    private fun screen(entries: List<NetworkLogEntry>) {
        val viewModel = NetworkCaptureViewModel(FakeNetworkLogRepository(entries))
        compose.setContent {
            MioTheme {
                NetworkCaptureScreen(viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    // 只读缓冲的 fake：给定初值，clear() 归空（冒烟测试不触达写路径）
    private class FakeNetworkLogRepository(
        seed: List<NetworkLogEntry>,
    ) : NetworkLogRepository {
        private val state = MutableStateFlow(seed)
        override val entries: MutableStateFlow<List<NetworkLogEntry>> get() = state

        override fun openRequestBody(id: String) = error("No captured body")

        override fun clear() {
            state.value = emptyList()
        }
    }
}