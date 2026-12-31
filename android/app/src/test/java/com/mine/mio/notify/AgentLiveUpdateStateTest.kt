package com.mine.mio.notify

import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentOutputKind
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.domain.tool.ApprovalRememberOption
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.QuestionOption
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentLiveUpdateStateTest {

    @Test
    fun `空会话集返回 null`() {
        assertNull(LiveUpdateDerivation.derive(emptyList()))
    }

    @Test
    fun `思考态保持干净不展示思考原文，工具态转中文名并抽关键参数`() {
        val meta = LiveSessionMeta(title = "调试", assistantName = "小澪")

        val thinkingAfterText = LiveSessionSnapshot(
            sessionId = "s1",
            startedAtMs = 100L,
            liveView = AgentLiveView("r1", AgentLiveView.Phase.STREAMING, null, null, output = AgentOutputKind.THINKING),
            parts = listOf(
                ChatMessagePart.Text("先看一下日志"),
                ChatMessagePart.Tool(name = "read_file", running = false),
                ChatMessagePart.Thinking("正在分析异常堆栈，有很多字数", finishedAt = null),
            ),
            meta = meta,
        )
        val thinkModel = LiveUpdateDerivation.derive(listOf(thinkingAfterText))!!
        assertEquals(LiveStage.THINKING, thinkModel.stage)
        assertEquals("思考中", thinkModel.chipText)
        assertEquals("小澪", thinkModel.title)
        assertEquals("正在思考", thinkModel.bodyText)

        val runningTool = thinkingAfterText.copy(
            liveView = AgentLiveView("r1", AgentLiveView.Phase.TOOL_EXECUTING, null, null, output = AgentOutputKind.TOOL),
            parts = thinkingAfterText.parts + ChatMessagePart.Tool(
                name = "shell",
                arguments = """{"cmd":"./gradlew test","timeout":60}""",
                running = true,
            ),
        )
        val toolModel = LiveUpdateDerivation.derive(listOf(runningTool))!!
        assertEquals(LiveStage.TOOL, toolModel.stage)
        assertEquals("调工具", toolModel.chipText)
        assertEquals("调用工具", toolModel.subText)
        assertEquals("执行命令 · ./gradlew test", toolModel.bodyText)

        // 新 2A 工具名友好标签覆盖验证
        assertEquals("读取文件", LiveUpdateDerivation.friendlyToolName("read_file"))
        assertEquals("写入文件", LiveUpdateDerivation.friendlyToolName("write_file"))
        assertEquals("修改文件", LiveUpdateDerivation.friendlyToolName("edit_file"))
        assertEquals("应用补丁", LiveUpdateDerivation.friendlyToolName("apply_patch"))
        assertEquals("删除文件", LiveUpdateDerivation.friendlyToolName("delete_file"))
        assertEquals("移动文件", LiveUpdateDerivation.friendlyToolName("move_file"))
        assertEquals("检索文件", LiveUpdateDerivation.friendlyToolName("glob"))
        assertEquals("搜索代码", LiveUpdateDerivation.friendlyToolName("grep"))
        assertEquals("浏览目录", LiveUpdateDerivation.friendlyToolName("list_files"))
        assertEquals("读取网页", LiveUpdateDerivation.friendlyToolName("web_fetch"))
        assertEquals("检索知识库", LiveUpdateDerivation.friendlyToolName("knowledge_search"))
        assertEquals("检索工具", LiveUpdateDerivation.friendlyToolName("tool_search"))
        assertEquals("读取输出", LiveUpdateDerivation.friendlyToolName("session_read_output"))
        assertEquals("交付文件", LiveUpdateDerivation.friendlyToolName("present_file"))
        assertEquals("向你提问", LiveUpdateDerivation.friendlyToolName("ask_user"))
        assertEquals("加载技能", LiveUpdateDerivation.friendlyToolName("skill_read"))
        assertEquals("查看技能", LiveUpdateDerivation.friendlyToolName("skill_list"))
        assertEquals("媒体创作", LiveUpdateDerivation.friendlyToolName("media_generate_image"))
        assertEquals("后台作业", LiveUpdateDerivation.friendlyToolName("job_input"))
        assertEquals("操控设备", LiveUpdateDerivation.friendlyToolName("device_act"))
        assertEquals("浏览网页", LiveUpdateDerivation.friendlyToolName("browser_open"))

        val toolWithoutHint = thinkingAfterText.copy(
            liveView = AgentLiveView("r1", AgentLiveView.Phase.TOOL_EXECUTING, null, null, output = AgentOutputKind.TOOL),
            parts = listOf(ChatMessagePart.Tool(name = "mcp__github__list_issues", arguments = "{}", running = true)),
        )
        val mcpToolModel = LiveUpdateDerivation.derive(listOf(toolWithoutHint))!!
        assertEquals("正在list issues", mcpToolModel.bodyText)

        val writing = thinkingAfterText.copy(
            liveView = AgentLiveView("r1", AgentLiveView.Phase.STREAMING, null, null, output = AgentOutputKind.REPLY),
            parts = listOf(
                ChatMessagePart.Thinking("已定位根因", finishedAt = 200L),
                ChatMessagePart.Text("## 修复说明\n- 已经帮你修复了 **权限判断** 问题。"),
            ),
        )
        val writeModel = LiveUpdateDerivation.derive(listOf(writing))!!
        assertEquals(LiveStage.WRITING, writeModel.stage)
        assertEquals("输出中", writeModel.chipText)
        assertEquals("修复说明 已经帮你修复了 权限判断 问题。", writeModel.bodyText)
    }

    @Test
    fun `重试态与准备态正确映射`() {
        val retrying = LiveSessionSnapshot(
            sessionId = "s1",
            startedAtMs = 100L,
            liveView = AgentLiveView(
                replyId = "r1",
                phase = AgentLiveView.Phase.AWAITING_FIRST,
                flowNode = null,
                retry = AgentRetry(attempt = 2, maxAttempts = 3, reason = "网络超时", delayMs = 1000L),
            ),
        )
        val retryModel = LiveUpdateDerivation.derive(listOf(retrying))!!
        assertEquals(LiveStage.RETRYING, retryModel.stage)
        assertEquals("重试中", retryModel.chipText)
        assertTrue(retryModel.subText!!.contains("2/3"))

        val preparing = LiveSessionSnapshot(sessionId = "s1", startedAtMs = 100L)
        val prepModel = LiveUpdateDerivation.derive(listOf(preparing))!!
        assertEquals(LiveStage.PREPARING, prepModel.stage)
        assertEquals("准备中", prepModel.chipText)
    }

    @Test
    fun `并发多会话按待审批大于待回答大于最近启动抢占展示`() {
        val writingNewer = LiveSessionSnapshot(
            sessionId = "s-new",
            startedAtMs = 500L,
            parts = listOf(ChatMessagePart.Text("正在写正文")),
            meta = LiveSessionMeta(assistantName = "桌宠"),
        )
        val questionMid = LiveSessionSnapshot(
            sessionId = "s-q",
            startedAtMs = 200L,
            questions = listOf(
                PendingQuestion(
                    id = "q1",
                    question = "选择构建变体？",
                    options = listOf(QuestionOption("Debug"), QuestionOption("Release")),
                    multiSelect = false,
                    createdAt = 250L,
                    sessionId = "s-q",
                ),
            ),
            meta = LiveSessionMeta(assistantName = "问答助手"),
        )
        val approvalOldest = LiveSessionSnapshot(
            sessionId = "s-approve",
            startedAtMs = 100L,
            approvals = listOf(
                ToolApprovalRequest(
                    id = "req-1",
                    sessionId = "s-approve",
                    toolName = "shell",
                    displayText = "rm -rf build/",
                    rememberOption = ApprovalRememberOption("rm:*", "本会话允许"),
                    riskWarning = "删除目录操作",
                ),
            ),
            meta = LiveSessionMeta(assistantName = "主助手"),
        )

        val pickedApproval = LiveUpdateDerivation.derive(listOf(writingNewer, questionMid, approvalOldest))!!
        assertEquals("s-approve", pickedApproval.sessionId)
        assertEquals(LiveStage.AWAITING_APPROVAL, pickedApproval.stage)
        assertEquals("待审批", pickedApproval.chipText)
        assertEquals("approval:req-1", pickedApproval.alertKey)
        assertEquals(2, pickedApproval.extraRunningCount)
        assertFalse(pickedApproval.canStop)

        val pickedQuestion = LiveUpdateDerivation.derive(listOf(writingNewer, questionMid))!!
        assertEquals("s-q", pickedQuestion.sessionId)
        assertEquals(LiveStage.AWAITING_QUESTION, pickedQuestion.stage)
        assertEquals("待回答", pickedQuestion.chipText)
        assertEquals("question:q1", pickedQuestion.alertKey)
        assertEquals(1, pickedQuestion.extraRunningCount)
    }

    @Test
    fun `完成预览取末段非空正文并清洗 Markdown 与空白`() {
        val preview = LiveUpdateDerivation.extractFinalPreview(
            listOf(
                ChatMessagePart.Thinking("思考过程"),
                ChatMessagePart.Text("**第一段**\n\n   - 第二行   [链接](https://example.com)"),
            ),
        )
        assertEquals("第一段 第二行 链接", preview)

        val fallback = LiveUpdateDerivation.extractFinalPreview(listOf(ChatMessagePart.Thinking("只有思考")))
        assertEquals("回复已完成，点按查看", fallback)
    }
}
