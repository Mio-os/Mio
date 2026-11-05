package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.parts.ReasoningStep
import com.mine.minechat.feature.chat.message.parts.ToolStep
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// 聊天消息链渲染冒烟：用最便宜的假数据钉 MessageBubble → parts → richtext → renderengine 渲染链。
// 只测单 part 级数据类可驱动的组件；断言走 string 资源，part 一律用完成态避开无限动画。
@RunWith(AndroidJUnit4::class)
class MessageChainSmokeTest {

    @get:Rule
    val compose = createComposeRule()

    private val res get() = InstrumentationRegistry.getInstrumentation().targetContext.resources

    @Test
    fun messageBubble_用户气泡正文渲染() {
        compose.setContent {
            MessageBubbleFixture {
                MessageBubble(
                    message = ChatMessage(
                        "u1", ChatRole.User,
                        listOf(ChatMessagePart.Text("帮我看看这段代码有什么问题")),
                        createdAt = 1_700_000_000_000L,
                    ),
                    versions = listOf("u1"),
                    onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                )
            }
        }
        compose.onNodeWithText("帮我看看这段代码有什么问题").assertIsDisplayed()
    }

    @Test
    fun messageBubble_助手链_思考工具正文统计全渲染() {
        compose.setContent {
            MessageBubbleFixture {
                MessageBubble(
                    message = ChatMessage(
                        "a1", ChatRole.Assistant,
                        listOf(
                            ChatMessagePart.Thinking("先读一下代码，再逐行检查潜在问题……"),
                            ChatMessagePart.Tool("web_search", "搜索结果：……", arguments = """{"query":"test"}"""),
                            ChatMessagePart.Text("这段代码主要有一个空指针风险。"),
                        ),
                        createdAt = 1_700_000_000_000L,
                        finishedAt = 1_700_000_004_500L,
                        usage = TokenUsage(promptTokens = 1284, cachedTokens = 640, completionTokens = 356),
                    ),
                    versions = listOf("a1"),
                    onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                    // 思考区展开（默认自动折叠会把 ReasoningStep 收起，看不到「思考」标签）
                    config = MessageDisplayConfig(autoCollapseThinking = false),
                )
            }
        }
        // 正文（经 TextPart → MarkdownBlocks → renderengine 全链）
        compose.onNodeWithText("这段代码主要有一个空指针风险。").assertIsDisplayed()
        // 工具行标签 = 「工具：<名>」
        compose.onNodeWithText(res.getString(R.string.chat_tool_prefix, "web_search")).assertIsDisplayed()
        // 思考标签（「思考」可能同时出现在折叠头等处 ⇒ 只钉存在性不钉计数）
        assertTrue(
            compose.onAllNodesWithText(res.getString(R.string.chat_thinking_title))
                .fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun toolStep_完成态渲染工具名() {
        compose.setContent {
            MessageBubbleFixture {
                ToolStep(ChatMessagePart.Tool("web_search", "结果文本", arguments = """{"q":1}"""))
            }
        }
        compose.onNodeWithText(res.getString(R.string.chat_tool_prefix, "web_search")).assertIsDisplayed()
    }

    @Test
    fun reasoningStep_完成态渲染思考标签() {
        compose.setContent {
            MessageBubbleFixture {
                // createdAt=0 ⇒ hasTiming=false ⇒ 标签走固定「思考」文案（不碰「思考了 %.1f 秒」的浮点/locale）
                ReasoningStep(ChatMessagePart.Thinking("推理正文", createdAt = 0L, finishedAt = 1_000L))
            }
        }
        compose.onNodeWithText(res.getString(R.string.chat_thinking_title)).assertIsDisplayed()
    }
}

// 统一套主题壳（组件渲染需要 MaterialTheme + designsystem 扩展色，与 @Preview 同款）。
@Composable
private fun MessageBubbleFixture(content: @Composable () -> Unit) {
    MineChatTheme(content = content)
}
