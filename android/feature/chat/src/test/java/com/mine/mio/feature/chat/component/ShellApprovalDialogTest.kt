package com.mine.mio.feature.chat.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
            toolName = "shell",
            displayText = "运行测试\n$ ./gradlew :platform:container:testDebugUnitTest",
            riskWarning = "此操作将修改工作区或执行宿主机命令，请确认后放行。",
        )
        assertEquals("运行测试", summary.subtitle)
        assertEquals("./gradlew :platform:container:testDebugUnitTest", summary.previewText)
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
            toolName = "apply_patch",
            displayText = """apply_patch {"patch":"*** Begin Patch\n*** Update File: a.kt\n*** Add File: b.kt\n*** End Patch"}""",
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
                        toolName = "shell",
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
                        toolName = "shell",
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

    @Test
    fun `splitApprovalHeaderAndBody 按结构化前缀与分隔符拆分且不误吞含关键词的普通命令`() {
        // 正例 1：显式 `\n$ ` 分隔符
        val dollar = splitApprovalHeaderAndBody("编译模块\n$ ./gradlew test")
        assertEquals("编译模块", dollar.subtitle)
        assertEquals("./gradlew test", dollar.body)

        // 正例 2：Shell 工具结构化模式/环境前缀（含原生 bash、容器、Root、ADB）
        val daemon = splitApprovalHeaderAndBody("常驻服务 · 原生环境（bash，以应用/宿主机身份运行）\n启动服务：pnpm dev")
        assertEquals("常驻服务 · 原生环境（bash，以应用/宿主机身份运行）", daemon.subtitle)
        assertEquals("启动服务：pnpm dev", daemon.body)

        val nativeBash = splitApprovalHeaderAndBody("原生环境（bash，以应用/宿主机身份运行）\nls -la")
        assertEquals("原生环境（bash，以应用/宿主机身份运行）", nativeBash.subtitle)
        assertEquals("ls -la", nativeBash.body)

        val rootEnv = splitApprovalHeaderAndBody("Root 特权环境（su，uid=0）\nid")
        assertEquals("Root 特权环境（su，uid=0）", rootEnv.subtitle)
        assertEquals("id", rootEnv.body)

        // 反例：普通多行脚本首行碰巧包含 root/shell/adb 字样，绝不得误拆成副标题吞掉第一行命令
        val plainScript = "echo root_dir && echo shell_ok\necho step_2"
        val unsplit = splitApprovalHeaderAndBody(plainScript)
        assertNull(unsplit.subtitle)
        assertEquals(plainScript, unsplit.body)
    }

    @Test
    fun `2A 新工具名准确映射审批标题且已退役旧名回落通用标题`() {
        var currentTool by mutableStateOf("write_file")
        compose.setContent {
            MioTheme(darkTheme = true) {
                ShellApprovalCard(
                    request = ToolApprovalRequest(
                        id = "req-$currentTool",
                        sessionId = "s1",
                        toolName = currentTool,
                        displayText = "demo",
                        riskWarning = null,
                    ),
                    onDecision = { _, _ -> },
                )
            }
        }

        val cases = listOf(
            "shell" to "允许执行命令？",
            "write_file" to "允许修改文件？",
            "edit_file" to "允许修改文件？",
            "apply_patch" to "允许修改文件？",
            "move_file" to "允许修改文件？",
            "delete_file" to "允许删除文件？",
            "agent_run" to "允许启动子代理？",
            "agent_send" to "允许启动子代理？",
            "legacy_shell" to "确认工具操作",
        )
        for ((tool, expectedTitle) in cases) {
            compose.runOnIdle { currentTool = tool }
            compose.waitForIdle()
            compose.onNodeWithText(expectedTitle).assertIsDisplayed()
        }
    }
}
