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

// 知识库详情页 Compose 布局冒烟（Robolectric / JVM）：只 setContent + waitForIdle，判断树能否被测量。
// 页面主体是 private，走公开 KnowledgeDetailScreen + fake VM；骨架 SettingsTabsPage，两页签各收 weight(1f) 有界高度
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KnowledgeDetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = LayoutMainDispatcherRule()

    private fun content(
        viewModel: KnowledgeDetailViewModel,
        kbId: String = "kb1",
    ) {
        compose.setContent {
            MineChatTheme {
                KnowledgeDetailScreen(
                    kbId = kbId,
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
        compose.waitForIdle()
    }

    // 文件页签空态：库已加载但文档为 0，走 EmptyStateHint 分支
    @Test
    fun `知识库详情文件页空态能完成布局`() {
        content(knowledgeDetailLayoutViewModel(base = KnowledgeBase(id = "kb1", name = "设定集")))
    }

    // 文件页签有数据：滑动删除卡片列表 + 自带纵滚
    @Test
    fun `知识库详情文件页有数据能完成布局`() {
        content(
            knowledgeDetailLayoutViewModel(
                base = KnowledgeBase(id = "kb1", name = "设定集"),
                docs = mapOf(
                    "kb1" to listOf(
                        KnowledgeDocument(
                            id = "d1",
                            kbId = "kb1",
                            name = "世界观.txt",
                            charCount = 1200,
                            chunkCount = 3,
                            status = KnowledgeDocumentStatus.READY,
                        ),
                    ),
                ),
            ),
        )
    }

    // 配置页签：onTabSelect 切到 1，名称/模型/两根滑杆全渲染
    @Test
    fun `知识库详情配置页能完成布局`() {
        val viewModel = knowledgeDetailLayoutViewModel(base = KnowledgeBase(id = "kb1", name = "设定集"))
        viewModel.onTabSelect(1)
        content(viewModel)
    }
}