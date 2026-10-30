package com.mine.minechat.feature.knowledge

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.KnowledgeDocument
import com.mine.minechat.core.model.KnowledgeDocumentStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 知识库列表页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观 —— 判断的是「这棵树能不能被测量」。
 *
 * 页面主体 `KnowledgeBaseScreenContent` 是 `private` ⇒ 走公开的
 * [KnowledgeBaseScreen] + 用 fake 仓库构造的 VM（见 `KnowledgeLayoutFakes.kt`）。
 * 骨架 = `SettingsPage`，且 `contentScrollable = summaries.isNotEmpty()`：
 *  - 空态：骨架**关**纵滚，让 `EmptyStateHint(fillMaxSize)` 落在有界高度里（崩溃高发区）；
 *  - 有数据：骨架**开**纵滚，卡片列交给它。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KnowledgeBaseScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = LayoutMainDispatcherRule()

    private fun content(viewModel: KnowledgeBaseViewModel) {
        // VM 必须在 setContent 之前建好：放进组合里会随每次重组重建（状态与副作用全丢）
        compose.setContent {
            MineChatTheme {
                KnowledgeBaseScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onKnowledgeBaseClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：整页无骨架滚动 + 提示文案撑满（`fillMaxSize` 落在无界容器的高发分支）。 */
    @Test
    fun `知识库列表页空态能完成布局`() {
        content(knowledgeBaseLayoutViewModel())
    }

    /** 有数据：`EntityCard` 卡片列 + 骨架滚动；摘要副标题由文档状态折叠而来。 */
    @Test
    fun `知识库列表页有数据能完成布局`() {
        content(
            knowledgeBaseLayoutViewModel(
                bases = listOf(KnowledgeBase(id = "kb1", name = "设定集")),
                docs = mapOf(
                    "kb1" to listOf(
                        KnowledgeDocument(
                            id = "d1",
                            kbId = "kb1",
                            name = "世界观.txt",
                            status = KnowledgeDocumentStatus.READY,
                        ),
                    ),
                ),
            ),
        )
    }
}