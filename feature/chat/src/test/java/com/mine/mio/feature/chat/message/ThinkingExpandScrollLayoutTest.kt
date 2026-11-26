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
import androidx.compose.ui.test.onAllNodesWithText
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
import kotlin.math.abs

// 手动展开契约（ui-rules.md §3.9，Robolectric / JVM）：
// ① 预计带内时展开中不逐帧补滚，停稳后最多补一次；大展开保住点击时读位。
// ② 展开整屏长思考再收起回到不足一屏后，自动回归跟随态（FAB 消失），唤起/收起键盘与展开前完全一致。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThinkingExpandScrollLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `带内展开停稳后最多补滚一次且大展开保住点击读位`() {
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
        compose.waitUntil(10000) { compose.onAllNodesWithText(userText).fetchSemanticsNodes().isNotEmpty() &&
            compose.onAllNodesWithText("简短回答正文。").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            fun sample(): ExpansionFrame {
                val userTop = compose.onNodeWithText(userText).getUnclippedBoundsInRoot().top.value
                val replyTop = compose.onNodeWithText("简短回答正文。").getUnclippedBoundsInRoot().top.value
                return ExpansionFrame(compose.mainClock.currentTime, userTop, replyTop - userTop)
            }
            val before = sample()
            compose.onNodeWithText("已思考", substring = true).performClick()
            val outer = List(60) {
                compose.mainClock.advanceTimeBy(16L)
                compose.waitForIdle()
                sample()
            }
            assertSettledExpansion(before, outer)
            assertFalse("带内展开应保持跟随",
                compose.onAllNodesWithContentDescription("回到底部").fetchSemanticsNodes().isNotEmpty())
            val innerClickTop = outer.last().userTop
            compose.onNodeWithText("思考了", substring = true).performClick()
            val inner = List(60) {
                compose.mainClock.advanceTimeBy(16L)
                compose.waitForIdle()
                sample()
            }
            println("EXPANSION inner before=${outer.last()} first=${inner.first()} final=${inner.last()}")
            assertTrue("内层必须确实产生超过跟随带的高度增长",
                inner.last().contentSpan - outer.last().contentSpan > FollowBandDp.value)
            inner.forEach { assertEquals("展开整屏思考正文应保住点击时读位", innerClickTop, it.userTop, 0.5f) }
            assertTrue("越带大展开应脱离并显示回底按钮",
                compose.onAllNodesWithContentDescription("回到底部").fetchSemanticsNodes().isNotEmpty())
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun assertSettledExpansion(before: ExpansionFrame, frames: List<ExpansionFrame>) {
        val points = listOf(before) + frames
        val moves = points.zipWithNext().withIndex().filter { (_, pair) -> abs(pair.second.userTop - pair.first.userTop) > 0.01f }
        val final = frames.last()
        println("EXPANSION outer before=$before moves=$moves final=$final")
        assertTrue("外层必须确实展开", final.contentSpan > before.contentSpan)
        assertTrue("展开过程中不能逐帧拉动，停稳后最多补滚一次：$moves", moves.size <= 1)
        val correction = before.userTop - final.userTop
        assertTrue("一次收口只允许向底部补滚且不超过24dp：$correction",
            correction >= -0.01f && correction <= FollowBandDp.value + 0.01f)
        moves.forEach { (index, _) ->
            // Relative span removes list translation. At the correction frame and every
            // later frame the expanded content must already have its final geometry.
            points.drop(index + 1).forEach {
                assertEquals("展开高度尚未停稳时不得补滚", final.contentSpan, it.contentSpan, 0.01f)
            }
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
        compose.waitUntil(10000) { compose.onAllNodesWithText(userText).fetchSemanticsNodes().isNotEmpty() &&
            compose.onAllNodesWithText("简短回答正文。").fetchSemanticsNodes().isNotEmpty() }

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

private data class ExpansionFrame(val time: Long, val userTop: Float, val contentSpan: Float)
