package com.mine.minechat.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Assistant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 助手·本地工具开关页 Compose 布局冒烟（Robolectric / JVM）。
// config == null 时知识/工作环境/生图分区提前 return，「有数据」那条必须让助手行存在。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantLocalToolsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun screen(assistants: List<Assistant>) {
        val viewModel = AssistantLocalToolsViewModel(
            FakeAssistantRepository(assistants),
            FakeKnowledgeBaseRepository(),
            FakeWorkEnvRepository(),
            FakeModelRepository(),
        )
        compose.setContent {
            MineChatTheme {
                AssistantLocalToolsScreen(
                    assistantId = "a1",
                    viewModel = viewModel,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 空态（助手查不到 ⇒ config = null）：只剩不依赖 config 的分区。
    @Test
    fun `助手本地工具页空态能完成布局`() {
        screen(emptyList())
    }

    // 有数据：config 非空 ⇒ 六个分区全渲染。
    @Test
    fun `助手本地工具页有数据能完成布局`() {
        screen(listOf(fakeAssistant()))
    }
}