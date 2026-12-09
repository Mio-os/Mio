package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionTimeline
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 子代理精细化作用域（只收不放）与 cache_prefix 缓存复用 fork 单测（P1-3）。
class AgentRunScopeAndForkTest {

    private fun fixture(): Triple<AgentRunTool, FakeTurnService, FakeSessionForkRepository> {
        val models = FakeModelRepository().apply {
            add(ModelInfo("m1", "Main", "claude-sonnet", "p1"))
            add(ModelInfo("m2", "Other", "gpt-5", "p1"))
        }
        val providers = FakeProviderRepository().apply {
            add(Provider("p1", "P", ProviderType.Claude, apiKey = "k"))
        }
        val sessions = FakeSessionRepository().apply {
            add(ChatSession(id = "parent-1", assistantId = "a1", title = "主会话", config = SessionConfig(chatModelId = "m1")))
        }
        val assistants = FakeAssistantRepository().apply {
            add(Assistant(id = "a1", name = "Mio", avatar = ""))
        }
        val messages = FakeMessageRepository().apply {
            // 造一条超 8k 的长历史，验证 window 与 cache_prefix 的区别
            val rows = (1..10).map { i ->
                ChatMessage(
                    id = "msg-$i",
                    role = if (i % 2 == 1) ChatRole.User else ChatRole.Assistant,
                    parts = listOf(ChatMessagePart.Text("段$i " + "a".repeat(2_000))),
                )
            }
            timeline = SessionTimeline(messages = rows, versions = emptyMap())
        }
        val turns = FakeTurnService()
        val forks = FakeSessionForkRepository()
        val deps = AgentToolDeps(
            models = models,
            providers = providers,
            streams = FakeStreamRepository(),
            sessions = sessions,
            assistants = assistants,
            selection = com.mine.mio.core.domain.ChatSelection(FakeSelectionStore(), sessions),
            turns = turns,
            forks = forks,
            messageRepo = messages,
        )
        return Triple(AgentRunTool(deps), turns, forks)
    }

    private fun callCtx(
        tool: AgentRunTool,
        permission: SessionPermission = SessionPermission.GUARDED,
        offeredTools: Set<String>? = setOf("workenv_read_file", "workenv_grep", "workenv_shell", "agent_run"),
    ) = ToolCallContext(
        tool = tool,
        name = AgentRunTool.TOOL_NAME,
        arguments = buildJsonObject {},
        sessionId = "parent-1",
        permission = permission,
        offeredToolNames = offeredTools,
    )

    @Test
    fun `权限只收不放且allowed_tools与父可用集强取交集`() = runBlocking {
        val (tool, turns, _) = fixture()
        val args = buildJsonObject {
            put("task", "只读审计代码")
            put("allowed_tools", JsonArray(listOf(JsonPrimitive("workenv_read_file"), JsonPrimitive("secret_unoffered"))))
            put("permission_mode", "full") // 企图在 GUARDED 父下提权到 full，必须被钳回 GUARDED
            put("max_steps", 12)
            put("role_prompt", "只做只读代码审计")
        }
        val res = tool.invoke(args, callCtx(tool, permission = SessionPermission.GUARDED))
        assertFalse(res.isError, "实际=${res.text}")
        val req = turns.requests.single()
        assertEquals(setOf("workenv_read_file"), req.allowedToolNames, "未开放给父的工具必须被剔除")
        assertEquals(SessionPermission.GUARDED, req.maxPermissionMode, "权限只收不放：不得从 GUARDED 提权到 FULL")
        assertEquals(12, req.maxSteps)
        assertEquals("只做只读代码审计", req.rolePromptOverride)
    }

    @Test
    fun `cache_prefix完整继承父会话时间线并拒绝换模型或改role_prompt`() = runBlocking {
        val (tool, _, forks) = fixture()
        // 换模型被拒
        val badModel = tool.invoke(
            buildJsonObject {
                put("task", "并行查 bug")
                put("fork_parent", true)
                put("fork_mode", "cache_prefix")
                put("model_id", "m2")
            },
            callCtx(tool),
        )
        assertTrue(badModel.isError && badModel.text.contains("同模型"))

        // 改 role_prompt 被拒
        val badRole = tool.invoke(
            buildJsonObject {
                put("task", "并行查 bug")
                put("fork_parent", true)
                put("fork_mode", "cache_prefix")
                put("role_prompt", "新指令")
            },
            callCtx(tool),
        )
        assertTrue(badRole.isError && badRole.text.contains("role_prompt"))

        // 合法 cache_prefix：完整继承全部 10 条历史（不被 8k 截断）
        val ok = tool.invoke(
            buildJsonObject {
                put("task", "并行查 bug")
                put("fork_parent", true)
                put("fork_mode", "cache_prefix")
                put("permission_mode", "plan")
            },
            callCtx(tool, permission = SessionPermission.FULL),
        )
        assertFalse(ok.isError, "实际=${ok.text}")
        val forkedIds = forks.calls.single().third
        assertEquals(10, forkedIds.size, "cache_prefix 必须完整继承父会话全部历史消息以复用 KV 缓存")
    }
}
