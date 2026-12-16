package com.mine.mio.feature.chat.message

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SingleTrackTimelineUiTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun pureGreetingShowsVersionSwitcherAndHidesRegenerateButton() {
        val greeting = ChatMessage("g1", ChatRole.Assistant, listOf(ChatMessagePart.Text("欢迎来到 Mio")))
        var swiped = 0
        rule.setContent {
            MioTheme {
                MessageList(
                    messages = listOf(greeting),
                    versions = mapOf("g1" to listOf("g1", "g2")),
                    actions = MessageListActions(onSwipeVersion = { _, delta -> swiped = delta }),
                )
            }
        }

        rule.onNodeWithText("1/2").assertIsDisplayed()
        rule.onNodeWithContentDescription("下一个版本").performClick()
        assertEquals(1, swiped)
        assertTrue(rule.onAllNodesWithContentDescription("重新生成").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun midTimelineRegenerateOpensConfirmDialogAndOnlyFiresAfterConfirm() {
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("第一句")))
        val a1 = ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("第一答")))
        val u2 = ChatMessage("u2", ChatRole.User, listOf(ChatMessagePart.Text("第二句")))
        val a2 = ChatMessage("a2", ChatRole.Assistant, listOf(ChatMessagePart.Text("第二答")))
        val regenerated = mutableListOf<String>()

        rule.setContent {
            MioTheme {
                MessageList(
                    messages = listOf(u1, a1, u2, a2),
                    versions = mapOf("a1" to listOf("a1", "a1_old")),
                    actions = MessageListActions(onRegenerate = { regenerated += it }),
                )
            }
        }

        // 有用户消息后，即使传入旧多版本映射也绝不渲染切换器
        assertTrue(rule.onAllNodesWithContentDescription("下一个版本").fetchSemanticsNodes().isEmpty())

        // 点第 2 条（a1，中段）重新生成 → 必弹危险确认框，点取消不执行，点确认才触发
        val retryButtons = rule.onAllNodesWithContentDescription("重新生成")
        retryButtons[1].performClick()
        rule.onNodeWithText("重新生成并清空后续对话？").assertIsDisplayed()
        rule.onNodeWithText("取消").performClick()
        assertTrue(regenerated.isEmpty())

        retryButtons[1].performClick()
        rule.onNodeWithText("确认重新生成").performClick()
        assertEquals(listOf("a1"), regenerated)

        // 点末条（a2，无下文）重新生成 → 直接执行无多余弹窗
        retryButtons[3].performClick()
        assertEquals(listOf("a1", "a2"), regenerated)
    }

    @Test
    fun activeServerStateCapabilitiesGateSandboxProperlyOnLocalJvmAndRust() {
        val localJvm = ActiveServerState(status = ActiveServerStatus.LOCAL, capabilities = emptySet())
        assertFalse(localJvm.hasCapability("sandbox"))
        assertTrue(localJvm.hasCapability("chat"))

        val localRustWithSandbox = ActiveServerState(
            status = ActiveServerStatus.CONNECTED,
            capabilities = setOf("chat", "sandbox"),
        )
        assertTrue(localRustWithSandbox.hasCapability("sandbox"))

        val localRustWithoutSandbox = ActiveServerState(
            status = ActiveServerStatus.CONNECTED,
            capabilities = setOf("chat"),
        )
        assertFalse(localRustWithoutSandbox.hasCapability("sandbox"))
    }
}
