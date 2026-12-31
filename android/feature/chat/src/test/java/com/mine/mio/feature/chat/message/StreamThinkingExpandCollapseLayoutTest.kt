package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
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
import com.mine.mio.feature.chat.message.parts.LocalOpenProcessSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetListTag
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetTag
import com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.turnProcessPillTag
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
    fun `流式思考转长正文时主列表零行内膨胀且离开读位后需显式回底并可自由上下滚动`() {
        val longThinking = (1..48).joinToString("\n") { "第 $it 步深度推理分析，把思考区撑满一整屏高度。" }
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("小猫咪")))
        var messages by mutableStateOf(listOf(u1))
        var generating by mutableStateOf(true)
        var openSheetId by mutableStateOf<String?>(null)

        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                CompositionLocalProvider(LocalOpenProcessSheet provides { openSheetId = it }) {
                    Box(Modifier.width(393.dp).height(600.dp)) {
                        MessageList(
                            messages = messages,
                            generation = MessageGenerationState(generating = generating),
                            innerPadding = PaddingValues(bottom = 80.dp),
                            sessionId = "s1",
                            sentMessageId = "u1",
                            config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                        )
                        val sheetMsg = messages.firstOrNull { it.id == openSheetId }
                        if (sheetMsg != null) {
                            ProcessExecutionSheet(
                                messageId = sheetMsg.id,
                                timeline = extractAssistantProcessTimeline(sheetMsg.parts),
                                isLiveStreaming = generating,
                                onDismiss = { openSheetId = null },
                            )
                        }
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

        // 1) 纯思考阶段：主列表不膨胀，回合顶栏右侧 TurnProcessPill 点开可看实时思考步骤
        compose.onNodeWithTag(turnProcessPillTag("a1")).assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
        compose.onNodeWithText("思考了", substring = true).assertIsDisplayed().performClick()
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithText("第 1 步深度推理分析", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("第 1 步深度推理分析", substring = true).assertIsDisplayed()
        compose.runOnIdle { openSheetId = null }
        compose.waitForIdle()

        // 2) 首段正文到达并撑超一屏后，用户上滑离开尾部进入读位
        val earlyPartial = (1..12).joinToString("\n\n") { "第 $it 段流式回答正文内容，用来撑开超过一屏的高度。" }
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
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithText("第 12 段", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitUntil(10_000L) {
            compose.mainClock.advanceTimeBy(100L)
            scrollAxis()?.let { it.second > 0f && it.first > 0f } == true
        }
        compose.waitForIdle()

        compose.onRoot().performTouchInput { swipeDown() }
        compose.waitForIdle()

        // 3) 继续流式输出剩余正文至结束：读位期间不得强拉回底
        for (k in listOf(16, 20, 25)) {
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
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithText("第 25 段", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(200L)
        compose.waitForIdle()

        val detachedAxis = scrollAxis()!!
        assertTrue(
            "User-detached reading must stay detached after completion: $detachedAxis",
            detachedAxis.second - detachedAxis.first > 50f,
        )

        // 4) 显式点击回底按钮恢复贴底，随后上下滑动照常可用
        compose.onNodeWithContentDescription("回到底部").performClick()
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        val returnedAxis = scrollAxis()!!
        assertTrue(
            "Explicit return-to-bottom must restore follow: $returnedAxis",
            returnedAxis.second - returnedAxis.first <= 50f,
        )

        compose.onRoot().performTouchInput { swipeDown() }
        compose.waitForIdle()
        val afterDown = scrollAxis()!!
        assertTrue("Expected swipeDown to scroll up: returned=$returnedAxis afterDown=$afterDown", afterDown.first < returnedAxis.first)

        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        val afterUp = scrollAxis()!!
        assertTrue("Expected swipeUp to scroll down: afterDown=$afterDown afterUp=$afterUp", afterUp.first > afterDown.first)
    }

    @Test
    fun `流式思考结束转短正文且内容小于锚点时弹出键盘仍应顶起列表`() {
        val longThinking = (1..48).joinToString("\n") { "第 $it 步深度推理分析，把思考区撑满一整屏高度。" }
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("小猫咪")))
        val shortBody = (1..4).joinToString("\n\n") { "第 $it 段短正文，整体高度小于底锚线。" }
        var messages by mutableStateOf(listOf(u1))
        var generating by mutableStateOf(true)
        var bottomInset by mutableStateOf(80.dp)
        var openSheetId by mutableStateOf<String?>(null)

        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                CompositionLocalProvider(LocalOpenProcessSheet provides { openSheetId = it }) {
                    Box(Modifier.width(393.dp).height(600.dp)) {
                        MessageList(
                            messages = messages,
                            generation = MessageGenerationState(generating = generating),
                            innerPadding = PaddingValues(bottom = bottomInset),
                            sessionId = "s1",
                            sentMessageId = "u1",
                            config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                        )
                        val sheetMsg = messages.firstOrNull { it.id == openSheetId }
                        if (sheetMsg != null) {
                            ProcessExecutionSheet(
                                messageId = sheetMsg.id,
                                timeline = extractAssistantProcessTimeline(sheetMsg.parts),
                                isLiveStreaming = generating,
                                onDismiss = { openSheetId = null },
                            )
                        }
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
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithText("第 4 段短正文", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()

        // 打开再关闭执行过程抽屉后弹键盘
        compose.onNodeWithTag(turnProcessPillTag("a1")).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
        compose.runOnIdle { openSheetId = null }
        compose.waitForIdle()

        val beforeKeyboard = scrollAxis()!!
        compose.runOnIdle { bottomInset = 380.dp }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()
        val afterKeyboard = scrollAxis()!!

        assertTrue(
            "Expected keyboard opening to push list up: before=$beforeKeyboard after=$afterKeyboard",
            afterKeyboard.first > 0f && afterKeyboard.second - afterKeyboard.first <= 50f,
        )
    }

    @Test
    fun `第一次对话流式思考期间打开执行过程抽屉可展开并上下滚动`() {
        val longThinking = (1..80).joinToString("\n") { "第 $it 步深度推理分析，把思考区撑满一整屏以上高度。" }
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("小猫咪")))
        var messages by mutableStateOf(listOf(u1))
        var openSheetId by mutableStateOf<String?>(null)

        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                CompositionLocalProvider(LocalOpenProcessSheet provides { openSheetId = it }) {
                    LookaheadScope {
                        Box(Modifier.width(393.dp).height(600.dp)) {
                            MessageList(
                                messages = messages,
                                generation = MessageGenerationState(generating = true),
                                innerPadding = PaddingValues(bottom = 80.dp),
                                sessionId = "s1",
                                sentMessageId = "u1",
                                config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                            )
                            val sheetMsg = messages.firstOrNull { it.id == openSheetId }
                            if (sheetMsg != null) {
                                ProcessExecutionSheet(
                                    messageId = sheetMsg.id,
                                    timeline = extractAssistantProcessTimeline(sheetMsg.parts),
                                    isLiveStreaming = true,
                                    onDismiss = { openSheetId = null },
                                )
                            }
                        }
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

        compose.onNodeWithTag(turnProcessPillTag("a1")).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("思考了", substring = true).performClick()
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithText("第 1 步深度推理分析", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()

        compose.onNodeWithTag(ProcessExecutionSheetListTag).assertIsDisplayed()
        compose.onNodeWithText("第 1 步深度推理分析", substring = true).assertIsDisplayed()
        val sheetScrollBefore = compose.onNodeWithTag(ProcessExecutionSheetListTag)
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        compose.onNodeWithTag(ProcessExecutionSheetListTag).performTouchInput { swipeUp() }
        compose.waitForIdle()
        val sheetScrollAfterUp = compose.onNodeWithTag(ProcessExecutionSheetListTag)
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertTrue(
            "ProcessExecutionSheet LazyColumn must actually scroll on swipeUp: before=$sheetScrollBefore after=$sheetScrollAfterUp",
            sheetScrollAfterUp > sheetScrollBefore,
        )
        compose.onNodeWithTag(ProcessExecutionSheetListTag).performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
    }

    @Test
    fun `空会话首挂后发送首条消息并从纯思考转长正文时仍应正常跟随与滚动`() {
        val longThinking = (1..40).joinToString("\n") { "第 $it 步深度推理分析。" }
        val longBody = (1..26).joinToString("\n\n") { "第 $it 段完整回答正文内容，确保超过首屏高度以验证滚动流畅性。" }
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
                            generation = MessageGenerationState(generating = sentId != null),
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

        // 1) 纯思考阶段：主列表无空气泡
        compose.runOnIdle {
            sentId = "u1"
            messages = listOf(
                u1,
                ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Thinking(longThinking))),
            )
        }
        compose.waitForIdle()
        assertTrue(
            "Pure streaming thinking must not render inline bubble trigger",
            compose.onAllNodesWithText("正在思考").fetchSemanticsNodes().isEmpty(),
        )

        // 2) 长正文到达后等待异步 Markdown 渲染就绪，验证正常跟底并可上下自由滚动
        compose.runOnIdle {
            messages = listOf(
                u1,
                ChatMessage(
                    "a1",
                    ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking(longThinking, createdAt = 1000L, finishedAt = 2500L),
                        ChatMessagePart.Text(longBody),
                    ),
                ),
            )
        }
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithText("第 26 段", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()

        val afterBody = scrollAxis()!!
        assertTrue("Expected scrollable body after empty start: $afterBody", afterBody.second > 0f)
        assertTrue("Empty-start stream must auto-follow down past top: $afterBody", afterBody.first > 0f)
        assertTrue(
            "Empty-start stream must settle within 50px of tail: $afterBody",
            afterBody.second - afterBody.first <= 50f,
        )

        compose.onRoot().performTouchInput { swipeDown() }
        compose.waitForIdle()
        val afterDown = scrollAxis()!!
        assertTrue("Expected swipeDown to scroll up from empty session start: before=$afterBody afterDown=$afterDown", afterDown.first < afterBody.first)

        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        val afterUp = scrollAxis()!!
        assertTrue("Expected swipeUp to scroll back down: afterDown=$afterDown afterUp=$afterUp", afterUp.first > afterDown.first)
    }
}
