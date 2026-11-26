package com.mine.mio.feature.chat.message.run

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.parts.richtext.LocalChatProjector
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 完整 Run 气泡重构回归门（Robolectric + Compose）：
 * 1) 整轮 Run 一键折叠后释放过程与正文、流式增长与完成绝不自动弹开；
 * 2) 过程区默认收为 1 行，点击平铺全部 31 个工具步骤；
 * 3) 同 runId 的触发行/助手段/轮内插话/续段合入同一 RunBubble 并整体折叠；
 * 4) 折叠状态三层完全独立（外层 Run / 过程区 / 单步详情）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RunBubbleTimelineTest {
    @get:Rule val compose = createComposeRule()
    private val projector = ChatPresentationProjector()

    @Test
    fun wholeRunCollapseUnmountsBodyAndStaysCollapsedAcrossStreamingAndCompletion() {
        var generating by mutableStateOf(true)
        var messages by mutableStateOf(
            listOf(
                ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("请执行长任务"))),
                ChatMessage(
                    id = "a1",
                    role = ChatRole.Assistant,
                    parts = listOf(
                        ChatMessagePart.Thinking("先查依赖", createdAt = 1000L, finishedAt = 2000L),
                        ChatMessagePart.Tool("read_file", "ok", arguments = "{}", running = true, toolCallId = "t1"),
                        ChatMessagePart.Text("流式第一段标题\n\n详细展开段落A"),
                    ),
                    runId = "run-1",
                ),
            ),
        )
        mountList(messagesProvider = { messages }, generatingProvider = { generating })

        // 默认外层展开，正文可见；过程区默认收成 1 行（工具详情未铺开）
        compose.onNodeWithText("详细展开段落A", substring = true).assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("工具：read_file").fetchSemanticsNodes().size)

        // 点击头部折叠整轮
        compose.onNodeWithContentDescription("折叠整轮").performClick()
        compose.waitForIdle()

        // 折叠后正文与过程区均已卸载，仅显示单条折叠摘要
        assertEquals(0, compose.onAllNodesWithText("详细展开段落A", substring = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("正在调用 read_file", substring = true).assertIsDisplayed()

        // 流式继续推进新工具 + 新正文 + 最终完结，均绝不自动重新展开！
        compose.runOnUiThread {
            messages = listOf(
                messages[0],
                ChatMessage(
                    id = "a1",
                    role = ChatRole.Assistant,
                    parts = listOf(
                        ChatMessagePart.Thinking("先查依赖", createdAt = 1000L, finishedAt = 2000L),
                        ChatMessagePart.Tool("read_file", "ok", arguments = "{}", running = false, toolCallId = "t1"),
                        ChatMessagePart.Tool("write_file", "done", arguments = "{}", running = false, toolCallId = "t2"),
                        ChatMessagePart.Text("流式第一段标题\n\n详细展开段落A\n\n最终完结正文"),
                    ),
                    runId = "run-1",
                ),
            )
            generating = false
        }
        compose.waitForIdle()

        assertEquals(0, compose.onAllNodesWithText("最终完结正文", substring = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("已完成 · 2 次工具", substring = true).assertIsDisplayed()

        // 再次点击展开整轮，最终完结正文立即恢复展示
        compose.onNodeWithContentDescription("展开整轮").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("最终完结正文", substring = true).assertIsDisplayed()
    }

    @Test
    fun processSectionDefaultsCollapsedToOneRowAndExpandsThirtyOneToolsInline() {
        val parts = buildList {
            add(ChatMessagePart.Thinking("思考 31 步", createdAt = 1000L, finishedAt = 3000L))
            repeat(31) { idx ->
                add(ChatMessagePart.Tool("tool_$idx", "res-$idx", arguments = "{\"i\":$idx}", running = false, toolCallId = "c$idx"))
            }
            add(ChatMessagePart.Text("全部工具执行完毕。"))
        }
        val messages = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("开始分析任务"))),
            ChatMessage("a31", ChatRole.Assistant, parts, runId = "run-31"),
        )
        mountList(messagesProvider = { messages }, generatingProvider = { false })

        // 默认过程区收成 1 行（31 个工具未平铺）
        compose.onNodeWithText("· 31 个工具", substring = true).assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("工具：tool_0").fetchSemanticsNodes().size)
        compose.onNodeWithText("全部工具执行完毕。", substring = true).assertIsDisplayed()

        // 点击过程折叠行平铺步骤列表
        compose.onNodeWithText("· 31 个工具", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("工具：tool_0", substring = true).assertIsDisplayed()
    }

    @Test
    fun multiSegmentRunWithSameRunIdCollapsesTogetherAsOneBubble() {
        val messages = listOf(
            ChatMessage(
                id = "trig",
                role = ChatRole.User,
                parts = listOf(ChatMessagePart.Text("定时任务触发")),
                source = MessageSource.SCHEDULE,
                runId = "run-multi",
            ),
            ChatMessage(
                id = "a1",
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("首行摘要\n\n第一段详细正文")),
                runId = "run-multi",
            ),
            ChatMessage(
                id = "rcpt",
                role = ChatRole.User,
                parts = listOf(ChatMessagePart.Text("子代理回报")),
                source = MessageSource.SUBAGENT,
                receiptPlacement = ReceiptPlacement.SAME_RUN,
                runId = "run-multi",
            ),
            ChatMessage(
                id = "a2",
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("合并最终汇总")),
                runId = "run-multi",
            ),
        )
        mountList(messagesProvider = { messages }, generatingProvider = { false })

        // 整轮只存在 1 个折叠整轮按钮（证明合入同一 RunBubble）
        assertEquals(1, compose.onAllNodesWithContentDescription("折叠整轮").fetchSemanticsNodes().size)
        compose.onNodeWithText("第一段详细正文", substring = true).assertIsDisplayed()
        compose.onNodeWithText("合并最终汇总", substring = true).assertIsDisplayed()

        compose.onNodeWithContentDescription("折叠整轮").performClick()
        compose.waitForIdle()

        assertEquals(0, compose.onAllNodesWithText("第一段详细正文", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("合并最终汇总", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun collapseStateLayersAreMutuallyIndependent() {
        val state = RunCollapseState()
        assertFalse(state.isRunCollapsed("r1"))
        assertFalse(state.isProcessExpanded("p1"))
        assertFalse(state.stepState("s1").value)

        state.toggleProcess("p1")
        state.stepState("s1").value = true
        state.toggleRun("r1")
        assertTrue(state.isRunCollapsed("r1"))
        assertTrue(state.isProcessExpanded("p1"))
        assertTrue(state.stepState("s1").value)

        state.setRunCollapsed("r1", false)
        assertFalse(state.isRunCollapsed("r1"))
        assertTrue(state.isProcessExpanded("p1"))
        assertTrue(state.stepState("s1").value)
    }

    @Test
    fun savedScrollMapsAnyMessageIdInsideRunToItsRunItemIndex() {
        val items = projectConversationItems(
            listOf(
                ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("hi"))),
                ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("seg1")), runId = "r1"),
                ChatMessage("a2", ChatRole.Assistant, listOf(ChatMessagePart.Text("seg2")), runId = "r1"),
            ),
        )
        assertEquals(0, itemIndexForSaved(SavedScroll("u1", 0), items))
        assertEquals(1, itemIndexForSaved(SavedScroll("a1", 0), items))
        assertEquals(1, itemIndexForSaved(SavedScroll("a2", 0), items))
        assertEquals(0, itemIndexForSaved(SavedScroll("missing", 0, previousId = "u1"), items))
    }

    private fun mountList(
        messagesProvider: () -> List<ChatMessage>,
        generatingProvider: () -> Boolean,
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalChatProjector provides projector) {
                MioTheme {
                    Box(Modifier.fillMaxSize()) {
                        MessageList(
                            messages = messagesProvider(),
                            generating = generatingProvider(),
                            versions = emptyMap(),
                            onRegenerate = {},
                            onSwipeVersion = { _, _ -> },
                            onDelete = {},
                            onEdit = { _, _ -> },
                            config = MessageDisplayConfig(assistantName = "Mio", markdownEnabled = true, latexEnabled = false),
                            sessionId = "test-session",
                            savedScroll = null,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }
}
