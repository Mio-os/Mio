package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.parts.LocalOpenProcessSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetTag
import com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.turnProcessPillTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// 执行过程底抽屉隔离与主列表读位稳定契约（Muse / Gemini 架构）：
// ① 点击气泡顶部 ProcessTriggerRow 打开独立 ProcessExecutionSheet 并在抽屉内行内展开长思考，
//    主对话列表的 userTop 与 replyTop 全程保持 0px 零位移，且不误触发主列表脱离态；
// ② 抽屉关闭后，主列表键盘顶起与收起行为与打开前完全一致；
// ③ 行内展开型内容（如 SummaryBlock）仍严格遵守 LocalListAnchor 读位暂停与收起复跟契约。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThinkingExpandScrollLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `点击执行过程在底抽屉展开长思考时主列表保持零位移且键盘跟随完全一致`() {
        val longThinking = (1..48).joinToString("\n") { "第 $it 步深度推理分析，把思考区撑满一整屏高度。" }
        val userText = (1..12).joinToString("\n") { "用户提问第 $it 行内容" }
        val assistantMsg = ChatMessage(
            "a1",
            ChatRole.Assistant,
            listOf(
                ChatMessagePart.Thinking(longThinking, createdAt = 1000L, finishedAt = 6000L),
                ChatMessagePart.Text("简短回答正文。"),
            ),
        )
        val messages = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text(userText))),
            assistantMsg,
        )
        var bottomBarDp by mutableStateOf(110.dp)
        var openSheetId by mutableStateOf<String?>(null)
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalOpenProcessSheet provides { openSheetId = it }) {
                    Box(Modifier.width(393.dp).height(800.dp)) {
                        MessageList(
                            messages = messages,
                            innerPadding = PaddingValues(bottom = bottomBarDp),
                            contentTopInset = 56.dp,
                            sessionId = "s-reattach",
                            config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                        )
                        if (openSheetId == assistantMsg.id) {
                            ProcessExecutionSheet(
                                messageId = assistantMsg.id,
                                timeline = extractAssistantProcessTimeline(assistantMsg.parts),
                                isLiveStreaming = false,
                                onDismiss = { openSheetId = null },
                            )
                        }
                    }
                }
            }
        }
        compose.waitUntil(10000) {
            compose.onAllNodesWithText(userText).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("简短回答正文。").fetchSemanticsNodes().isNotEmpty()
        }

        fun userTop(): Float = compose.onNodeWithText(userText).getUnclippedBoundsInRoot().top.value
        fun replyTop(): Float = compose.onNodeWithText("简短回答正文。").getUnclippedBoundsInRoot().top.value
        fun fabVisible(): Boolean = compose.onAllNodesWithContentDescription("回到底部").fetchSemanticsNodes().isNotEmpty()

        val initUserTop = userTop()
        val initReplyTop = replyTop()
        assertFalse(fabVisible())

        // 打开前对照：弹键盘把底端顶到键盘上方，收键盘回原位
        bottomBarDp = 410.dp
        compose.waitForIdle()
        val baselineImeUserTop = userTop()
        val baselineImeReplyTop = replyTop()
        assertTrue("打开抽屉前弹键盘应将回复顶至键盘上方", baselineImeReplyTop < initReplyTop)
        assertFalse(fabVisible())

        bottomBarDp = 110.dp
        compose.waitForIdle()
        assertEquals(initUserTop, userTop(), 0.5f)
        assertFalse(fabVisible())

        // 点回合顶栏右侧流程胶囊打开执行过程抽屉，并在抽屉内行内展开长思考：主列表零位移、零脱离
        compose.onNodeWithTag(turnProcessPillTag("a1")).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
        compose.onNodeWithText("思考了", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("第 1 步深度推理分析", substring = true).assertIsDisplayed()

        // 关闭抽屉后校验主列表坐标纹丝不动
        compose.runOnUiThread { openSheetId = null }
        compose.waitForIdle()
        assertEquals("打开并展开执行过程抽屉不得移动主列表用户消息位置", initUserTop, userTop(), 0.5f)
        assertEquals("打开并展开执行过程抽屉不得移动主列表回复正文位置", initReplyTop, replyTop(), 0.5f)
        assertFalse("抽屉关闭后主列表不应滞留回底按钮", fabVisible())

        // 抽屉关闭后再弹键盘：行为与打开前完全一致
        for (h in listOf(170.dp, 250.dp, 330.dp, 410.dp)) {
            bottomBarDp = h
            compose.waitForIdle()
        }
        assertEquals("关闭抽屉后再弹键盘的顶起位置应与之前一致", baselineImeUserTop, userTop(), 1f)
        assertEquals("关闭抽屉后再弹键盘的回复位置应与之前一致", baselineImeReplyTop, replyTop(), 1f)
        assertFalse("弹键盘跟随贴底时不应出现回底按钮", fabVisible())

        for (h in listOf(330.dp, 250.dp, 170.dp, 110.dp)) {
            bottomBarDp = h
            compose.waitForIdle()
        }
        assertEquals(initUserTop, userTop(), 0.5f)
        assertFalse(fabVisible())
    }

    @Test
    fun `行内摘要块展开保住点击读位且收起回不足一屏后静默复跟`() {
        val longSummary = (1..48).joinToString("\n") { "第 $it 条历史上下文摘要要点，撑满一整屏高度。" }
        val userText = (1..10).joinToString("\n") { "用户提问第 $it 行内容" }
        val messages = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text(userText))),
            ChatMessage(
                "s1",
                ChatRole.Assistant,
                listOf(ChatMessagePart.Summary(longSummary, foldedFromId = "u0", foldedToId = "u1")),
            ),
        )
        compose.setContent {
            MioTheme {
                Box(Modifier.width(393.dp).height(800.dp)) {
                    MessageList(
                        messages = messages,
                        innerPadding = PaddingValues(bottom = 110.dp),
                        contentTopInset = 56.dp,
                        sessionId = "s-summary-expand",
                        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                    )
                }
            }
        }
        compose.waitUntil(10000) {
            compose.onAllNodesWithText(userText).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("上下文摘要").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()

        fun userTop(): Float = compose.onNodeWithText(userText).getUnclippedBoundsInRoot().top.value
        fun fabVisible(): Boolean = compose.onAllNodesWithContentDescription("回到底部").fetchSemanticsNodes().isNotEmpty()

        val beforeTop = userTop()
        assertFalse(fabVisible())

        compose.onNodeWithContentDescription("展开摘要").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("第 1 条历史上下文摘要要点", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()
        assertEquals("行内展开摘要块超出一屏时应保住点击读位", beforeTop, userTop(), 1f)
        assertTrue("行内大展开超出一屏后应显示回底按钮", fabVisible())

        compose.onNodeWithContentDescription("收起摘要").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()
        assertEquals(beforeTop, userTop(), 1f)
        assertFalse("收起回到不足一屏后应静默复跟隐藏回底按钮", fabVisible())
    }
}
