package com.mine.mio.feature.chat.component

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShellApprovalDialogTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `精简摘要正确拆分说明与短命令且过滤泛化样板警告`() {
        val summary = summarizeApprovalDisplay(
            toolName = "workenv_shell",
            displayText = "运行测试\n$ ./gradlew :core:workenv:test",
            riskWarning = "此操作将修改工作区或执行宿主机命令，请确认后放行。",
        )
        assertEquals("运行测试", summary.subtitle)
        assertEquals("./gradlew :core:workenv:test", summary.previewText)
        assertFalse(summary.expandable)
        assertNull(summary.riskWarning)
    }

    @Test
    fun `原始大段 JSON 与多文件补丁收口为简短摘要并允许展开全文`() {
        val longPrompt = "调研任务内容".repeat(40)
        val jsonSummary = summarizeApprovalDisplay(
            toolName = "agent_run",
            displayText = """agent_run {"prompt":"$longPrompt","role":"researcher"}""",
            riskWarning = null,
        )
        assertFalse("预览不应裸露原始 JSON", jsonSummary.previewText.contains("{\"prompt\""))
        assertTrue(jsonSummary.previewText.length <= 140)
        assertTrue(jsonSummary.expandable)

        val patchSummary = summarizeApprovalDisplay(
            toolName = "workenv_apply_patch",
            displayText = """workenv_apply_patch {"patch":"*** Begin Patch\n*** Update File: a.kt\n*** Add File: b.kt\n*** End Patch"}""",
            riskWarning = null,
        )
        assertEquals("应用补丁：a.kt, b.kt", patchSummary.previewText)
        assertTrue(patchSummary.expandable)
    }

    @Test
    fun `短命令弹窗简洁展示且按钮回调准确`() {
        var decided: Pair<Boolean, String?>? = null
        compose.setContent {
            MioTheme(darkTheme = true) {
                ShellApprovalCard(
                    request = ToolApprovalRequest(
                        id = "req-short",
                        sessionId = "s1",
                        toolName = "workenv_shell",
                        displayText = "检查状态\n$ git status",
                        riskWarning = "此操作将修改工作区或执行宿主机命令，请确认后放行。",
                    ),
                    onDecision = { allow, pattern -> decided = allow to pattern },
                )
            }
        }

        compose.onNodeWithText("允许执行命令？").assertIsDisplayed()
        compose.onNodeWithText("检查状态").assertIsDisplayed()
        compose.onNodeWithText("git status").assertIsDisplayed()
        compose.onNodeWithText("展开完整内容").assertDoesNotExist()
        compose.onNodeWithText("此操作将修改工作区或执行宿主机命令，请确认后放行。").assertDoesNotExist()

        compose.onNodeWithText("仅放行此条").performClick()
        assertEquals(true to null, decided)
    }

    @Test
    fun `超长多行脚本默认折叠并在点选展开后展示尾部与真实高危警示`() {
        val sixLineScript = (1..6).joinToString("\n") { "echo step_$it" }
        compose.setContent {
            MioTheme(darkTheme = true) {
                ShellApprovalCard(
                    request = ToolApprovalRequest(
                        id = "req-long",
                        sessionId = "s1",
                        toolName = "workenv_shell",
                        displayText = sixLineScript,
                        riskWarning = "含破坏性命令，执行后可能无法撤销",
                    ),
                    onDecision = { _, _ -> },
                )
            }
        }

        compose.onNodeWithText("含破坏性命令，执行后可能无法撤销").assertIsDisplayed()
        compose.onNodeWithText("展开完整内容").assertIsDisplayed()
        compose.onNodeWithText("echo step_6", substring = true).assertDoesNotExist()

        compose.onNodeWithText("展开完整内容").performClick()
        compose.onNodeWithText("收起").assertIsDisplayed()
        compose.onNodeWithText("echo step_6", substring = true).assertExists()
    }
}
