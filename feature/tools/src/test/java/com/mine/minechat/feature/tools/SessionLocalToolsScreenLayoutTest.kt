package com.mine.minechat.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.ChatSelection
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 会话·本地工具页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 骨架归属：[SessionLocalToolsScreen] 套 `SettingsPage`，正文是 [SessionLocalToolsBody]
 * （六分区，与助手版共用同一批组件，数据面换成会话快照）。
 *
 * **数据面**：`config` 由「会话快照 ∨ 助手出厂值」合成，两者都空 ⇒ `null`（新聊天未落库态），
 * 各分区按空处理。要测非空主体就得让「当前助手」可解析（见第二条）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SessionLocalToolsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun screen(selection: ChatSelection) {
        val viewModel = SessionLocalToolsViewModel(
            selection,
            FakeSessionRepository(),
            FakeAssistantRepository(listOf(fakeAssistant())),
            FakeKnowledgeBaseRepository(),
            FakeWorkEnvRepository(),
            FakeModelRepository(),
        )
        compose.setContent {
            MineChatTheme {
                SessionLocalToolsScreen(
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：未选中助手/会话（新聊天）⇒ `config = null`，分区全部按空值渲染。 */
    @Test
    fun `会话本地工具页空态能完成布局`() {
        screen(fakeSelection())
    }

    /** 有数据：当前助手可解析 ⇒ 生效配置由助手出厂值定型，六分区全渲染。 */
    @Test
    fun `会话本地工具页有数据能完成布局`() {
        screen(fakeSelection().apply { restoreAssistant("a1") })
    }
}