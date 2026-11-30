package com.mine.mio.core.runtime

import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.SessionLifecycleHook
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.lifecycle.TurnStoppingInput
import com.mine.mio.core.domain.lifecycle.TurnStoppingResult
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PluggableHookV2IntegrationTest {

    @Test
    fun `会话作用域 TurnLifecycleHook 的 onTurnStopping 无缝桥接 AgentLoop 实现同轮续跑`() = runTest {
        val f = Fixture(backgroundScope, answers("初稿完成", "终稿（含配图说明）"))
        f.registry.registerTurnHook(
            object : TurnLifecycleHook {
                override val id = "session.auto_illustrate"
                override suspend fun onTurnStopping(context: TurnStoppingInput): TurnStoppingResult =
                    if (context.continuationCount == 0 && context.lastAssistantText.contains("初稿")) {
                        TurnStoppingResult.Continue("请为上文补充配图说明并完善收尾", reason = "auto-illustrate")
                    } else {
                        TurnStoppingResult.AllowStop
                    }
            },
            scope = HookScope.Session("s"),
        )

        val accepted = f.send.send(SendChat("s", NewChat("a", "m"), parts("写一段故事"), "req1", null)) as SendChatResult.Accepted
        val run = requireNotNull(f.queries.awaitRun(accepted.runId))
        assertEquals(AgentRunView.State.COMPLETED, run.state)
        assertEquals(2, f.stream.requests.size)
        assertTrue(f.stream.requests[1].messages.flatMap { it.texts }.any { "补充配图说明" in it })
        val reply = f.messages.rows.single { it.id == run.resultMessageId }
        val text = reply.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        assertTrue(text.contains("终稿（含配图说明）"), "实际文本: $text")
    }

    @Test
    fun `会话创建触发 SessionLifecycleHook(STARTUP) 且删除会话自动回收 Session 作用域钩子`() = runTest {
        val f = Fixture(backgroundScope, answers("ok"))
        val events = mutableListOf<String>()
        f.registry.registerSessionHook(
            object : SessionLifecycleHook {
                override val id = "global.session_tracker"
                override suspend fun onSessionEvent(input: SessionLifecycleInput): List<String> {
                    events += "${input.source}:${input.sessionId}"
                    return emptyList()
                }
            },
        )

        val createdId = requireNotNull(f.runtime.kernel.createSession("a"))
        assertTrue(events.contains("${SessionLifecycleSource.STARTUP}:$createdId"))

        f.registry.registerTurnHook(
            object : TurnLifecycleHook { override val id = "temp.session_hook" },
            scope = HookScope.Session(createdId),
        )
        f.registry.registerSessionHook(
            object : SessionLifecycleHook {
                override val id = "scoped.session_delete_observer"
                override suspend fun onSessionEvent(input: SessionLifecycleInput): List<String> {
                    events += "scoped-${input.source}:${input.sessionId}"
                    return emptyList()
                }
            },
            scope = HookScope.Session(createdId),
        )
        assertTrue(f.registry.turnHooks(createdId).any { it.id == "temp.session_hook" })

        f.runtime.kernel.deleteSession(createdId)
        assertTrue(events.contains("scoped-${SessionLifecycleSource.DELETE}:$createdId"), "Session 作用域 DELETE 钩子应在 clearScope 之前触发")
        assertTrue(f.registry.turnHooks(createdId).none { it.id == "temp.session_hook" })
    }

    @Test
    fun `FlowTurnService 异常时同样触发 TurnLifecycleHook onTurnError`() = runTest {
        val f = Fixture(backgroundScope, listOf(listOf(com.mine.mio.core.model.ChatStreamEvent.Failed("flow boom"))))
        f.graph = com.mine.mio.core.model.FlowGraph(
            id = "g-err",
            name = "FailFlow",
            nodes = listOf(com.mine.mio.core.model.FlowNode("n1", "FailNode")),
            edges = listOf(
                com.mine.mio.core.model.FLOW_START to "n1",
                "n1" to com.mine.mio.core.model.FLOW_END,
            ).map { com.mine.mio.core.model.FlowEdge(it.first, it.second) },
        )
        f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(
            config = com.mine.mio.core.model.SessionConfig(
                chatModelId = "m",
                runMode = com.mine.mio.core.model.RunMode.FLOW,
                flowId = "g-err",
            ),
        )
        val errorEvents = mutableListOf<Pair<Boolean, String?>>()
        f.registry.registerTurnHook(
            object : TurnLifecycleHook {
                override val id = "test.flow_error_observer"
                override suspend fun onTurnError(context: com.mine.mio.core.domain.lifecycle.TurnErrorContext) {
                    errorEvents += context.aborted to context.error.message
                }
            },
        )

        val accepted = f.send.send(SendChat("s", NewChat("a", "m"), parts("go"), "req-flow-err", null)) as SendChatResult.Accepted
        val run = requireNotNull(f.queries.awaitRun(accepted.runId))
        assertEquals(AgentRunView.State.FAILED, run.state)
        assertEquals(1, errorEvents.size)
        assertEquals(false, errorEvents.single().first)
    }
}
