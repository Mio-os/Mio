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

// 抓包页 Compose 布局冒烟（Robolectric/JVM）：只 setContent + waitForIdle，判断树能否被测量
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NetworkCaptureScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    // 空缓冲：内容列为空（骨架单滚动 + 零子项）
    @Test
    fun `网络抓包页空态能完成布局`() {
        screen(emptyList())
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
            MineChatTheme {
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