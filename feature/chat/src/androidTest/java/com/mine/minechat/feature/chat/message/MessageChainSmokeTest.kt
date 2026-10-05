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

/**
 * 聊天消息链渲染冒烟（③-3b 收官批，2026-09-26）：给 ④ 拆包 B批里**假数据最便宜、
 * 渲染链最深**的一截（MessageBubble → parts → richtext → renderengine）钉机器闸。
 *
 * 覆盖口径（用户裁定，防无限铺开）：只测「单 part 级数据类即可驱动」的组件；
 * ChatScaffoldContent / MessageList / ChatDrawer / ComposerBottomRow 等整页装配件
 * **不写冒烟**——假 UiState 构造成本比测试贵一个量级，由编译门 + @Preview + 拆包后真机手测兜底。
 *
 * 断言全部走 string 资源取期望文案（改文案不破测试）；刻意用**完成态** part
 * （finishedAt 非空 / running=false / createdAt=0）避开 ReasoningStep 的 50ms 计时循环
 * 与 ToolStep 的 infiniteTransition——无限动画会让 waitForIdle 永挂。
 */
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

/** 统一套主题壳（组件渲染需要 MaterialTheme + designsystem 扩展色，与 @Preview 同款）。 */
@Composable
private fun MessageBubbleFixture(content: @Composable () -> Unit) {
    MineChatTheme(content = content)
}
