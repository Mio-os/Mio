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

// 知识库列表页 Compose 布局冒烟（Robolectric / JVM）：只 setContent + waitForIdle，判断树能否被测量。
// 页面主体是 private，走公开 KnowledgeBaseScreen + fake VM；空态骨架关纵滚让 EmptyStateHint 落有界高度
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KnowledgeBaseScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = LayoutMainDispatcherRule()

    private fun content(viewModel: KnowledgeBaseViewModel) {
        // VM 必须在 setContent 之前建好：放进组合里会随重组重建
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

    // 空态：整页无骨架滚动 + 提示文案撑满
    @Test
    fun `知识库列表页空态能完成布局`() {
        content(knowledgeBaseLayoutViewModel())
    }

    // 有数据：EntityCard 卡片列 + 骨架滚动；摘要副标题由文档状态折叠而来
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