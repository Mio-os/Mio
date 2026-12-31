package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.parts.LocalOpenProcessSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheet
import com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// 聊天消息链渲染冒烟：用最便宜的假数据钉 MessageBubble → parts → richtext → renderengine 渲染链。
// 只测单 part 级数据类可驱动的组件；断言走 string 资源，part 一律用完成态避开无限动画。
@RunWith(AndroidJUnit4::class)
class MessageChainSmokeTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun ensureStyleBootstrap() {
        StyleSystemBootstrap.initialize(
            colorSource = AndroidColorSource,
            colorCatalog = AndroidColorCatalogFacade,
            devController = MioBuiltInStylePacks.devController(),
            primaryPackId = MioBuiltInStylePacks.PRIMARY_PACK_ID,
            builtInPacks = MioBuiltInStylePacks.builtIn,
        )
    }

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
        val assistantMessage = ChatMessage(
            "a1", ChatRole.Assistant,
            listOf(
                ChatMessagePart.Thinking("先读一下代码，再逐行检查潜在问题……", createdAt = 1_000L, finishedAt = 2_000L),
                ChatMessagePart.Tool("web_search", "搜索结果：……", arguments = """{"query":"test"}"""),
                ChatMessagePart.Text("这段代码主要有一个空指针风险。"),
            ),
            createdAt = 1_700_000_000_000L,
            finishedAt = 1_700_000_004_500L,
            usage = TokenUsage(promptTokens = 1284, cachedTokens = 640, completionTokens = 356),
        )
        compose.setContent {
            MessageBubbleFixture {
                var openSheetId by remember { mutableStateOf<String?>(null) }
                CompositionLocalProvider(LocalOpenProcessSheet provides { openSheetId = it }) {
                    MessageBubble(
                        message = assistantMessage,
                        versions = listOf("a1"),
                        onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                    )
                    if (openSheetId == assistantMessage.id) {
                        ProcessExecutionSheet(
                            messageId = assistantMessage.id,
                            timeline = extractAssistantProcessTimeline(assistantMessage.parts),
                            isLiveStreaming = false,
                            onDismiss = { openSheetId = null },
                        )
                    }
                }
            }
        }
        // 正文（经 TextPart → MarkdownBlocks → renderengine 全链）
        compose.onNodeWithText("这段代码主要有一个空指针风险。").assertIsDisplayed()
        val thinking = compose.onNodeWithText(res.getString(R.string.chat_thinking_seconds, 1f))
        thinking.assertDoesNotExist()
        compose.onNodeWithText(res.getString(R.string.chat_process_done_tools, 1f, 1)).performClick()
        thinking.assertIsDisplayed()
        compose.onNodeWithText(res.getString(R.string.chat_tool_prefix, "web_search")).assertIsDisplayed()
        val details = compose.onNodeWithText("先读一下代码，再逐行检查潜在问题……")
        details.assertDoesNotExist()
        thinking.performClick()
        details.assertIsDisplayed()
    }
}

// 统一套主题壳（组件渲染需要 MaterialTheme + designsystem 扩展色，与 @Preview 同款）。
@Composable
private fun MessageBubbleFixture(content: @Composable () -> Unit) {
    MioTheme(content = content)
}
