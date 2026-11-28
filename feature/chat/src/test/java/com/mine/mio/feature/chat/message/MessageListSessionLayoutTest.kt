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
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h800dp-xhdpi")
class MessageListSessionLayoutTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var root: RootForTest

    @Test fun directSessionReplacementDoesNotCarryReadingOrAnOpenSummary() {
        var session by mutableStateOf("A")
        var text by mutableStateOf("B initial")
        var padding by mutableStateOf(80.dp)
        val summary = ChatMessagePart.Summary("SUMMARY_BODY\n" + "阅读行\n".repeat(45), "from", "to", 1L)
        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                Box(Modifier.width(393.dp).height(800.dp)) {
                    // The call site intentionally has no key/AnimatedContent around the list.
                    MessageList(
                        messages = if (session == "A") listOf(ChatMessage("a", ChatRole.Assistant, listOf(summary)))
                            else listOf(ChatMessage("b", ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))),
                        generating = false, versions = emptyMap(),
                        onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                        innerPadding = PaddingValues(bottom = padding), sessionId = session, restoreCold = true,
                        config = MessageDisplayConfig(markdownEnabled = false, latexEnabled = false, avatarSurge = false),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("上下文摘要").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
        val reading = sample()
        assertTrue("The actual summary click must establish reading", reading.detached)
        assertTrue(reading.position < reading.maximum)

        // A same-session recomposition must leave the manually opened content and read position intact.
        compose.runOnIdle { padding = 81.dp }
        compose.waitForIdle()
        assertEquals(reading.position, sample().position, 0.1f)
        assertTrue(sample().detached)

        compose.runOnIdle { session = "B" }
        compose.waitForIdle()
        compose.runOnIdle { text = "B_BODY\n" + "新会话正文\n".repeat(70) + "B_END" }
        compose.waitForIdle()
        val fresh = sample()
        assertTrue("The new session really contains scrollable content", fresh.maximum > 0f)
        assertEquals("The previous held-reading intent must not stop B growth", fresh.maximum, fresh.position, 0.1f)
        assertFalse(fresh.detached)

        compose.runOnIdle { session = "A" }
        compose.waitForIdle()
        compose.onNodeWithText("SUMMARY_BODY", substring = true).assertDoesNotExist()
        assertFalse("A new list lifecycle must not inherit B's transient state", sample().detached)
    }

    @Test fun subagentEventTriggerCardShowsAndHidesLoadingIndicatorStrictlyByModelRequestState() {
        val trigger = ChatMessage(
            id = "receipt-1",
            role = ChatRole.User,
            parts = listOf(ChatMessagePart.Text("【子代理报告】调研完成")),
            source = MessageSource.SUBAGENT,
            receiptPlacement = ReceiptPlacement.NEW_RUN,
        )
        var messages by mutableStateOf(listOf(trigger))
        var awaiting by mutableStateOf(true)
        compose.setContent {
            MioTheme {
                Box(Modifier.width(393.dp).height(800.dp)) {
                    MessageList(
                        messages = messages,
                        generating = true,
                        awaitingFirstToken = awaiting,
                        versions = emptyMap(),
                        onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                        innerPadding = PaddingValues(bottom = 80.dp), sessionId = "subagent-s",
                        config = MessageDisplayConfig(markdownEnabled = false, latexEnabled = false, avatarSurge = false),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(GeneratingIndicatorTag).assertExists()

        // Empty live assistant placeholder after the event card still shows the indicator until first response.
        compose.runOnIdle {
            messages = listOf(trigger, ChatMessage("reply-2", ChatRole.Assistant, emptyList()))
        }
        compose.waitForIdle()
        compose.onNodeWithTag(GeneratingIndicatorTag).assertExists()

        // Once the model starts streaming, the indicator disappears.
        compose.runOnIdle {
            awaiting = false
            messages = listOf(trigger, ChatMessage("reply-2", ChatRole.Assistant, listOf(ChatMessagePart.Text("收到报告"))))
        }
        compose.waitForIdle()
        compose.onNodeWithTag(GeneratingIndicatorTag).assertDoesNotExist()
    }

    private fun sample(): Position = compose.runOnIdle {
        val nodes = allNodes(root.semanticsOwner.unmergedRootSemanticsNode).filter { it.layoutInfo.isPlaced }.toList()
        val range = nodes.first { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null }
            .config[SemanticsProperties.VerticalScrollAxisRange]
        Position(range.value(), range.maxValue(), nodes.any {
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("回到底部") == true
        })
    }

    private fun allNodes(node: SemanticsNode): Sequence<SemanticsNode> = sequence {
        yield(node)
        node.children.forEach { yieldAll(allNodes(it)) }
    }

    private data class Position(val position: Float, val maximum: Float, val detached: Boolean)
}
