package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// 路线 A 聊天列表回归（Robolectric / JVM）：
// ① 临界不足一屏展开思考向下延伸时，页面整体零上跳；
// ② 展开整屏长思考再收起回到不足一屏后，自动回归跟随态（FAB 消失），唤起/收起键盘与展开前完全一致。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThinkingExpandScrollLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `临界不足一屏展开思考向下延伸时页面零上跳`() {
        val longThinking = (1..48).joinToString("\n") { "第 $it 步深度推理分析，把思考区撑满一整屏高度。" }
        val userText = (1..13).joinToString("\n") { "用户提问第 $it 行内容" }
        val messages = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text(userText))),
            ChatMessage(
                "a1",
                ChatRole.Assistant,
                listOf(
                    ChatMessagePart.Thinking(longThinking, createdAt = 1000L, finishedAt = 6000L),
                    ChatMessagePart.Text("简短回答正文。"),
                ),
            ),
        )
        compose.setContent {
            MioTheme {
                Box(Modifier.width(393.dp).height(800.dp)) {
                    MessageList(
                        messages = messages,
                        generating = false,
                        versions = emptyMap(),
                        onRegenerate = {},
                        onSwipeVersion = { _, _ -> },
                        onDelete = {},
                        onEdit = { _, _ -> },
                        innerPadding = PaddingValues(bottom = 110.dp),
                        contentTopInset = 56.dp,
                        sessionId = "s-boundary",
                        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                    )
                }
            }
        }
        compose.waitForIdle()
        val initialTop = compose.onNodeWithText(userText).getUnclippedBoundsInRoot().top.value

        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("已思考", substring = true).performClick()
            repeat(60) {
                compose.mainClock.advanceTimeBy(16L)
                compose.waitForIdle()
                val currentTop = compose.onNodeWithText(userText).getUnclippedBoundsInRoot().top.value
                assertEquals("展开外层思考行不应触发整页上跳", initialTop, currentTop, 0.5f)
            }
            compose.onNodeWithText("思考了", substring = true).performClick()
            repeat(60) {
                compose.mainClock.advanceTimeBy(16L)
                compose.waitForIdle()
                val currentTop = compose.onNodeWithText(userText).getUnclippedBoundsInRoot().top.value
                assertEquals("展开整屏思考正文不应触发整页上跳", initialTop, currentTop, 0.5f)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `展开整屏思考再收起回底后不卡死脱离态且键盘跟随与展开前一致`() {
        val longThinking = (1..48).joinToString("\n") { "第 $it 步深度推理分析，把思考区撑满一整屏高度。" }
        val userText = (1..12).joinToString("\n") { "用户提问第 $it 行内容" }
        val messages = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text(userText))),
            ChatMessage(
                "a1",
                ChatRole.Assistant,
                listOf(
                    ChatMessagePart.Thinking(longThinking, createdAt = 1000L, finishedAt = 6000L),
                    ChatMessagePart.Text("简短回答正文。"),
                ),
            ),
        )
        var bottomBarDp by mutableStateOf(110.dp)
        compose.setContent {
            MioTheme {
                Box(Modifier.width(393.dp).height(800.dp)) {
                    MessageList(
                        messages = messages,
                        generating = false,
                        versions = emptyMap(),
                        onRegenerate = {},
                        onSwipeVersion = { _, _ -> },
                        onDelete = {},
                        onEdit = { _, _ -> },
                        innerPadding = PaddingValues(bottom = bottomBarDp),
                        contentTopInset = 56.dp,
                        sessionId = "s-reattach",
                        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                    )
                }
            }
        }
        compose.waitForIdle()

        fun userTop(): Float = compose.onNodeWithText(userText).getUnclippedBoundsInRoot().top.value
        fun replyTop(): Float = compose.onNodeWithText("简短回答正文。").getUnclippedBoundsInRoot().top.value
        fun fabVisible(): Boolean = compose.onAllNodesWithContentDescription("回到底部").fetchSemanticsNodes().isNotEmpty()

        val initUserTop = userTop()
        val initReplyTop = replyTop()
        assertFalse(fabVisible())

        // 展开前对照：弹键盘应把底端顶到键盘上方，收键盘回原位
        bottomBarDp = 410.dp
        compose.waitForIdle()
        val baselineImeUserTop = userTop()
        val baselineImeReplyTop = replyTop()
        assertTrue("展开前弹键盘应将回复顶至键盘上方", baselineImeReplyTop < initReplyTop)
        assertFalse(fabVisible())

        bottomBarDp = 110.dp
        compose.waitForIdle()
        assertEquals(initUserTop, userTop(), 0.5f)
        assertFalse(fabVisible())

        // 展开整屏思考：超出一屏，应出现回底 FAB 且顶部不动
        compose.onNodeWithText("已思考", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("思考了", substring = true).performClick()
        compose.waitForIdle()
        assertEquals(initUserTop, userTop(), 0.5f)
        assertTrue("展开超出一屏后应显示回底按钮", fabVisible())

        // 收起思考回不足一屏：必须自动解除脱离态、隐藏 FAB
        compose.onNodeWithText("思考了", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("已思考", substring = true).performClick()
        compose.waitForIdle()
        assertEquals(initUserTop, userTop(), 0.5f)
        assertEquals(initReplyTop, replyTop(), 0.5f)
        assertFalse("收起回不足一屏后回底按钮必须消失", fabVisible())

        // 收起后再弹键盘：行为与展开前完全一致
        for (h in listOf(170.dp, 250.dp, 330.dp, 410.dp)) {
            bottomBarDp = h
            compose.waitForIdle()
        }
        assertEquals("收起后再弹键盘的顶起位置应与展开前一致", baselineImeUserTop, userTop(), 1f)
        assertEquals("收起后再弹键盘的回复位置应与展开前一致", baselineImeReplyTop, replyTop(), 1f)
        assertFalse("弹键盘跟随贴底时不应出现回底按钮", fabVisible())

        for (h in listOf(330.dp, 250.dp, 170.dp, 110.dp)) {
            bottomBarDp = h
            compose.waitForIdle()
        }
        assertEquals(initUserTop, userTop(), 0.5f)
        assertFalse(fabVisible())
    }
}
