package com.mine.mio.core.agent

import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// REQ 级重拼契约（2026-11-14）：每个 REQ 开局按当时的库真值重拼前缀、原样接回本 RUN 尾巴；
// 轮间瘦身 / 溢出恢复改写过消息表后本 RUN 冻结重拼（不复拼、不冲掉压缩产物）。
class AgentLoopReassembleTest {

    private val info = AgentSessionInfo("s1", "a1", "gpt-4o")
    private val userInput = listOf(PromptMessage("user", listOf("你好")))

    private fun call(id: String) = ToolCall(id, "read_file", buildJsonObject { put("path", "a.md") })

    // 步结果夹具（同 AgentLoopTest 口径：带最小 usage，供轮间预算分支）
    private fun step(text: String, calls: List<ToolCall> = emptyList()) =
        AgentStepResult(text, calls, TokenUsage(promptTokens = 1, completionTokens = 1))

    // 现读库的前缀（每步内容不同，模拟中途改了预设/世界书）
    private fun prefixOf(step: Int) = PromptMessage("system", listOf("P$step"))

    @Test
    fun `每个请求都重新组装，且新前缀接回本 RUN 尾巴`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("", listOf(call("c2"))), step("最终答")),
            onAssemble = { step -> listOf(prefixOf(step)) + userInput },
        )

        val result = AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        assertEquals(3, result.steps)
        // 契约：三个 REQ 各组装一次（0/1/2）
        assertEquals(listOf(0, 1, 2), ports.assembledSteps)
        // 步 1：新前缀 P1 + 原始 user + 回填的 assistant/tool
        val second = ports.requestedMessages[1]
        assertEquals(listOf("system", "user", "assistant", "tool"), second.map { it.role })
        assertEquals(listOf("P1"), second[0].texts, "第二步必须用重拼后的前缀")
        // 步 2：前缀换 P2，尾巴仍是历史 + 两对工具消息（不丢、不重）
        val third = ports.requestedMessages[2]
        assertEquals(listOf("P2"), third[0].texts)
        assertEquals(1, third.count { it.texts.contains("你好") }, "原始 user 只出现一次")
        assertEquals(2, third.count { it.role == "tool" }, "两轮工具结果都在")
    }

    @Test
    fun `轮间瘦身改写了消息表则本 RUN 冻结重拼`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("", listOf(call("c2"))), step("最终答")),
            onAssemble = { step -> listOf(prefixOf(step)) + userInput },
            // 第一次轮间瘦身就把工具结果清成占位符（模拟越过预算线）
            onBeforeNext = { _, messages ->
                messages.map { m -> if (m.role == "tool") m.copy(texts = listOf("CLEARED")) else m }
            },
        )

        AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        // 冻结：首轮瘦身之后本 RUN 不再组装（assembledSteps 只有开局那一次）
        assertEquals(listOf(0), ports.assembledSteps, "瘦身之后本 RUN 不得再重拼")
        val third = ports.requestedMessages[2]
        assertEquals(listOf("P0"), third[0].texts, "前缀停在最后一次组装产物，不被冲掉")
        assertTrue(third.filter { it.role == "tool" }.all { it.texts == listOf("CLEARED") }, "压缩产物必须原样保留")
    }

    @Test
    fun `溢出恢复改写消息表后同样冻结重拼`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("", listOf(call("c2"))), step("最终答")),
            onAssemble = { step -> listOf(prefixOf(step)) + userInput },
            rewriteAt = 2,
        )

        AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        // 步 2 端口回传 rewritten；若无冻结，步 3 会按 prefixLen 切表把 assistant 切进「尾巴之前」而丢消息
        assertEquals(listOf(0, 1), ports.assembledSteps, "改写之后本 RUN 不得再重拼")
        val third = ports.requestedMessages[2]
        assertEquals("user", third.first().role, "沿用端口改写后的表，不再插回前缀")
        assertEquals(3, third.size, "改写表 + 本步 assistant + 本步工具结果")
    }

    @Test
    fun `插话跨重拼只出现一次`() = runTest {
        lateinit var loop: AgentLoop<List<PromptMessage>>
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("最终答")),
            onRequest = { step -> if (step == 1) loop.steer(PromptMessage("user", listOf("补充一句"))) },
            steerInjection = true,
            onAssemble = { step -> listOf(prefixOf(step)) + userInput },
        )
        loop = AgentLoop(ports, info, RecordingRecorder())

        loop.run(userInput)

        val second = ports.requestedMessages[1]
        assertEquals(1, second.count { it.texts.contains("补充一句") }, "插话在重拼后的表里只能有一份")
        assertEquals(listOf("P1"), second[0].texts, "插话不得打断重拼（前缀仍是新的）")
        // 重拼后 = 新前缀 + user + 回填 assistant/tool，插话追加在表尾
        assertEquals(listOf("system", "user", "assistant", "tool", "user"), second.map { it.role })
    }

    @Test
    fun `单回合配置版本号未变时默认冻结首拼前缀不重拼`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("", listOf(call("c2"))), step("最终答")),
            onAssemble = { step -> listOf(prefixOf(step)) + userInput },
            onPrefixRevision = { "rev-1" },
        )

        val result = AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        assertEquals(3, result.steps)
        assertEquals(listOf(0), ports.assembledSteps, "配置版本号未变时仅首步组装，后续步冻结保 KV 缓存")
        assertEquals(listOf("P0"), ports.requestedMessages[1][0].texts)
        assertEquals(listOf("P0"), ports.requestedMessages[2][0].texts)
        assertEquals(2, ports.requestedMessages[2].count { it.role == "tool" })
    }

    @Test
    fun `单回合中途配置版本号变化时立刻解冻重拼并保持后续冻结`() = runTest {
        var revision = "rev-1"
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("", listOf(call("c2"))), step("最终答")),
            onRequest = { step -> if (step == 1) revision = "rev-2" },
            onAssemble = { step -> listOf(prefixOf(step)) + userInput },
            onPrefixRevision = { revision },
        )

        val result = AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        assertEquals(3, result.steps)
        assertEquals(listOf(0, 1), ports.assembledSteps, "仅在版本号变化的步重拼一次，步 2 继续冻结")
        assertEquals(listOf("P0"), ports.requestedMessages[0][0].texts)
        assertEquals(listOf("P1"), ports.requestedMessages[1][0].texts, "改完预设后下一步立即拿到新前缀")
        assertEquals(listOf("P1"), ports.requestedMessages[2][0].texts, "新版本冻结后步 2 复用 P1")
    }
}