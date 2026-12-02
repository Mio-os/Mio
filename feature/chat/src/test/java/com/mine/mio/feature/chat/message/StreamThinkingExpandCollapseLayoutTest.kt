package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamThinkingExpandCollapseLayoutTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var root: RootForTest

    private fun scrollAxis(): Pair<Float, Float>? {
        val all = mutableListOf<Pair<Float, Float>>()
        fun visit(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.let {
                all += it.value() to it.maxValue()
            }
            node.children.forEach(::visit)
        }
        visit(root.semanticsOwner.unmergedRootSemanticsNode)
        return all.maxByOrNull { it.second }
    }

    @Test
    fun `流式生成期间展开思考再折叠后即使下方已有正文仍应恢复自动跟随`() {
        val longThinking = (1..48).joinToString("\n") { "第 $it 步深度推理分析，把思考区撑满一整屏高度。" }
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("小猫咪")))
        var messages by mutableStateOf(listOf(u1))
        var generating by mutableStateOf(true)

        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                Box(Modifier.width(393.dp).height(600.dp)) {
                    MessageList(
                        messages = messages,
                        generating = generating,
                        awaitingFirstToken = false,
                        versions = emptyMap(),
                        onRegenerate = {},
                        onSwipeVersion = { _, _ -> },
                        onDelete = {},
                        onEdit = { _, _ -> },
                        innerPadding = PaddingValues(bottom = 80.dp),
                        sessionId = "s1",
                        sentMessageId = "u1",
                        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.runOnIdle {
            messages = listOf(
                u1,
                ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Thinking(longThinking))),
            )
        }
        compose.waitForIdle()

        // 1) 展开外层「正在思考」与内层思考正文，撑出视口触发 PausedByExpansion
        compose.onNodeWithText("正在思考", substring = true).performClick()
        compose.mainClock.advanceTimeBy(120L)
        compose.waitForIdle()
        compose.onNodeWithText("秒", substring = true).performClick()
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()

        // 2) 展开状态下开始输出正文，使折叠思考后列表仍超出视口
        val earlyPartial = (1..6).joinToString("\n\n") { "第 $it 段流式回答正文内容，用来撑开超过一屏的高度。" }
        compose.runOnIdle {
            messages = listOf(
                u1,
                ChatMessage(
                    "a1",
                    ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking(longThinking),
                        ChatMessagePart.Text(earlyPartial),
                    ),
                ),
            )
        }
        compose.mainClock.advanceTimeBy(120L)
        compose.waitForIdle()

        // 3) 折叠外层「正在思考」，折叠完成后应从 PausedByExpansion 恢复 Following
        compose.onNodeWithText("正在思考", substring = true).performClick()
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()

        // 4) 继续流式输出剩余正文，应自动跟随到底部
        for (k in listOf(10, 15, 20, 25)) {
            val partial = (1..k).joinToString("\n\n") { "第 $it 段流式回答正文内容，用来撑开超过一屏的高度。" }
            compose.runOnIdle {
                messages = listOf(
                    u1,
                    ChatMessage(
                        "a1",
                        ChatRole.Assistant,
                        listOf(
                            ChatMessagePart.Thinking(longThinking, createdAt = 1000L, finishedAt = 5000L),
                            ChatMessagePart.Text(partial),
                        ),
                    ),
                )
            }
            compose.mainClock.advanceTimeBy(200L)
            compose.waitForIdle()
        }
        compose.runOnIdle { generating = false }
        compose.waitForIdle()

        val finalAxis = scrollAxis()!!
        assertTrue(
            "Expected auto-follow to bottom after collapse+stream, got $finalAxis",
            finalAxis.second > 500f && finalAxis.second - finalAxis.first <= 50f,
        )

        compose.onRoot().performTouchInput { swipeDown() }
        compose.waitForIdle()
        val afterDown = scrollAxis()!!
        assertTrue("Expected swipeDown to scroll up: final=$finalAxis afterDown=$afterDown", afterDown.first < finalAxis.first)

        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        val afterUp = scrollAxis()!!
        assertTrue("Expected swipeUp to scroll down: afterDown=$afterDown afterUp=$afterUp", afterUp.first > afterDown.first)
    }

    @Test
    fun `生成期间展开思考并在完成后收起且内容小于锚点时弹出键盘仍应顶起列表`() {
        val longThinking = (1..48).joinToString("\n") { "第 $it 步深度推理分析，把思考区撑满一整屏高度。" }
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("小猫咪")))
        val shortBody = (1..4).joinToString("\n\n") { "第 $it 段短正文，收起思考后整体高度小于底锚线。" }
        var messages by mutableStateOf(listOf(u1))
        var generating by mutableStateOf(true)
        var bottomInset by mutableStateOf(80.dp)

        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                Box(Modifier.width(393.dp).height(600.dp)) {
                    MessageList(
                        messages = messages,
                        generating = generating,
                        awaitingFirstToken = false,
                        versions = emptyMap(),
                        onRegenerate = {},
                        onSwipeVersion = { _, _ -> },
                        onDelete = {},
                        onEdit = { _, _ -> },
                        innerPadding = PaddingValues(bottom = bottomInset),
                        sessionId = "s1",
                        sentMessageId = "u1",
                        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.runOnIdle {
            messages = listOf(
                u1,
                ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Thinking(longThinking))),
            )
        }
        compose.waitForIdle()

        // 1) 展开外层 + 内层思考
        compose.onNodeWithText("正在思考", substring = true).performClick()
        compose.mainClock.advanceTimeBy(120L)
        compose.waitForIdle()
        compose.onNodeWithText("秒", substring = true).performClick()
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()

        // 2) 生成完成（短正文 + finishedAt）
        compose.runOnIdle {
            generating = false
            messages = listOf(
                u1,
                ChatMessage(
                    "a1",
                    ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking(longThinking, createdAt = 1000L, finishedAt = 5000L),
                        ChatMessagePart.Text(shortBody),
                    ),
                ),
            )
        }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()

        // 3) 完成后收起思考，此时内容高度小于底锚线
        compose.onNodeWithText("已思考", substring = true).performClick()
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        val beforeKeyboard = scrollAxis()!!
        println("BEFORE KEYBOARD axis=$beforeKeyboard")

        // 4) 弹出键盘（底栏 + IME 抬高）
        compose.runOnIdle { bottomInset = 380.dp }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()
        val afterKeyboard = scrollAxis()!!
        println("AFTER KEYBOARD axis=$afterKeyboard")

        assertTrue(
            "Expected keyboard opening to push list up: before=$beforeKeyboard after=$afterKeyboard",
            afterKeyboard.first > 0f && afterKeyboard.second - afterKeyboard.first <= 50f,
        )
    }

    @Test
    fun `第一次对话流式思考展开期间应能正常上下滚动`() {
        val longThinking = (1..80).joinToString("\n") { "第 $it 步深度推理分析，把思考区撑满一整屏以上高度。" }
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("小猫咪")))
        var messages by mutableStateOf(listOf(u1))

        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                LookaheadScope {
                    Box(Modifier.width(393.dp).height(600.dp)) {
                        MessageList(
                            messages = messages,
                            generating = true,
                            awaitingFirstToken = false,
                            versions = emptyMap(),
                            onRegenerate = {},
                            onSwipeVersion = { _, _ -> },
                            onDelete = {},
                            onEdit = { _, _ -> },
                            innerPadding = PaddingValues(bottom = 80.dp),
                            sessionId = "s1",
                            sentMessageId = "u1",
                            config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.runOnIdle {
            messages = listOf(
                u1,
                ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Thinking(longThinking))),
            )
        }
        compose.waitForIdle()

        compose.onNodeWithText("正在思考", substring = true).performClick()
        compose.mainClock.advanceTimeBy(120L)
        compose.waitForIdle()
        compose.onNodeWithText("秒", substring = true).performClick()
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()

        val afterExpand = scrollAxis()!!
        println("EXPANDED THINKING axis=$afterExpand")

        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        val afterUp = scrollAxis()!!
        println("EXPANDED THINKING AFTER SWIPE UP axis=$afterUp")

        compose.onRoot().performTouchInput { swipeDown() }
        compose.waitForIdle()
        val afterDown = scrollAxis()!!
        println("EXPANDED THINKING AFTER SWIPE DOWN axis=$afterDown")

        assertTrue("Expected swipeUp to scroll down while thinking expanded: before=$afterExpand afterUp=$afterUp", afterUp.first > afterExpand.first)
        assertTrue("Expected swipeDown to scroll back up while thinking expanded: afterUp=$afterUp afterDown=$afterDown", afterDown.first < afterUp.first)
    }

    @Test
    fun `空会话首挂后发送首条消息并展开长思考时仍应正常跟随与滚动`() {
        val longThinking = (1..80).joinToString("\n") { "第 $it 步深度推理分析，把思考区撑满一整屏以上高度。" }
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("小猫咪")))
        var messages by mutableStateOf<List<ChatMessage>>(emptyList())
        var sentId by mutableStateOf<String?>(null)

        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                LookaheadScope {
                    Box(Modifier.width(393.dp).height(600.dp)) {
                        MessageList(
                            messages = messages,
                            generating = sentId != null,
                            awaitingFirstToken = false,
                            versions = emptyMap(),
                            onRegenerate = {},
                            onSwipeVersion = { _, _ -> },
                            onDelete = {},
                            onEdit = { _, _ -> },
                            innerPadding = PaddingValues(bottom = 80.dp),
                            sessionId = "s4",
                            sentMessageId = sentId,
                            config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.runOnIdle {
            sentId = "u1"
            messages = listOf(
                u1,
                ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Thinking(longThinking))),
            )
        }
        compose.waitForIdle()

        compose.onNodeWithText("正在思考", substring = true).performClick()
        compose.mainClock.advanceTimeBy(120L)
        compose.waitForIdle()
        compose.onNodeWithText("秒", substring = true).performClick()
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()

        val afterExpand = scrollAxis()!!
        println("EMPTY START EXPANDED axis=$afterExpand")

        if (afterExpand.first > 0f) {
            compose.onRoot().performTouchInput { swipeDown() }
            compose.waitForIdle()
            val afterDown = scrollAxis()!!
            println("EMPTY START AFTER SWIPE DOWN axis=$afterDown")
            assertTrue("Expected swipeDown to scroll up from empty session start: before=$afterExpand afterDown=$afterDown", afterDown.first < afterExpand.first)
            compose.onRoot().performTouchInput { swipeUp() }
            compose.waitForIdle()
            val afterUp = scrollAxis()!!
            println("EMPTY START AFTER SWIPE UP axis=$afterUp")
            assertTrue("Expected swipeUp to scroll back down: afterDown=$afterDown afterUp=$afterUp", afterUp.first > afterDown.first)
        } else {
            compose.onRoot().performTouchInput { swipeUp() }
            compose.waitForIdle()
            val afterUp = scrollAxis()!!
            println("EMPTY START AFTER SWIPE UP axis=$afterUp")
            assertTrue("Expected swipeUp to scroll down from empty session start: before=$afterExpand afterUp=$afterUp", afterUp.first > afterExpand.first)
        }
    }
}
