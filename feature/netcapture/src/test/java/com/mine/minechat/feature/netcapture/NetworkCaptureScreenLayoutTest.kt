package com.mine.minechat.feature.netcapture

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.NetworkLogRepository
import com.mine.minechat.core.model.NetworkLogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 网络请求抓包页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 *
 * 骨架归属：[NetworkCaptureScreen] → `SettingsPage`（默认整页单滚动），页内是 `Column` + 逐条
 * [com.mine.minechat.feature.netcapture.component.NetworkLogCard]（缓冲上限 50 条，故直接 forEach
 * 不用 LazyColumn）。空缓冲时内容列为空——骨架的 `fillMaxSize + verticalScroll` 仍在，
 * 是最容易「无界高度」的一条。
 *
 * 页面主体 `NetworkCaptureContent` 是 `private`，只能经公开的 [NetworkCaptureScreen] 挂载：
 * 显式传入用空 fake 仓库（[NetworkLogRepository]）构造的 VM，完全绕开 Koin。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NetworkCaptureScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    /** 空缓冲：内容列为空（骨架单滚动 + 零子项）。 */
    @Test
    fun `网络抓包页空态能完成布局`() {
        screen(emptyList())
    }

    /** 有记录：一条最小卡片（最简记录 = 只有方法 + URL）。 */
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
            MineChatTheme {
                NetworkCaptureScreen(viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    /** 只读缓冲的 fake：给定初值，`clear()` 归空（冒烟测试不点，永远不会触达写路径）。 */
    private class FakeNetworkLogRepository(
        seed: List<NetworkLogEntry>,
    ) : NetworkLogRepository {
        private val state = MutableStateFlow(seed)
        override val entries: MutableStateFlow<List<NetworkLogEntry>> get() = state

        override fun clear() {
            state.value = emptyList()
        }
    }
}