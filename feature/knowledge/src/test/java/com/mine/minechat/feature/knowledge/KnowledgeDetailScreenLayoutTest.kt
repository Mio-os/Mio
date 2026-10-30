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
 * 知识库详情页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观 —— 判断的是「这棵树能不能被测量」。
 *
 * 页面主体 `KnowledgeDetailContent` 是 `private` ⇒ 走公开的 [KnowledgeDetailScreen] +
 * fake 仓库构造的 VM（见 `KnowledgeLayoutFakes.kt`）。骨架 = `SettingsTabsPage`
 * （悬浮药丸 + 内容从药丸下穿过），两页签各自收 `weight(1f)` 的有界高度：
 *  - 文件页签空态：`EmptyStateHint` 吃 `weight(1f)` 的 modifier；
 *  - 文件页签有数据：卡片列表**自带 verticalScroll**（骨架不滚，正好避开双层同向滚动）；
 *  - 配置页签：表单同样自带 verticalScroll + 两根滑杆。
 */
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

    /** 文件页签空态：库已加载（有名字）但文档为 0、陈旧块为 0 ⇒ 走 `EmptyStateHint` 分支。 */
    @Test
    fun `知识库详情文件页空态能完成布局`() {
        content(knowledgeDetailLayoutViewModel(base = KnowledgeBase(id = "kb1", name = "设定集")))
    }

    /** 文件页签有数据：滑动删除卡片列表 + 自带纵滚，落在 `weight(1f)` 有界高度里。 */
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

    /** 配置页签：页签切到 1（`onTabSelect` 是 VM 状态入口，非点击）⇒ 名称/模型/两根滑杆全渲染。 */
    @Test
    fun `知识库详情配置页能完成布局`() {
        val viewModel = knowledgeDetailLayoutViewModel(base = KnowledgeBase(id = "kb1", name = "设定集"))
        viewModel.onTabSelect(1)
        content(viewModel)
    }
}