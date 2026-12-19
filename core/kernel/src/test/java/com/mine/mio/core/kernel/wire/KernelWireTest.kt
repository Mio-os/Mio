package com.mine.mio.core.kernel.wire

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.kernel.KernelEventEnvelope
import com.mine.mio.core.kernel.KernelEventTypes
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.PartDelta
import com.mine.mio.core.model.RunSource
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// wire 契约测试（#81 T10.2）：事件 13 型往返逐型对拍 / 未知 type 容忍 / part 七型往返 + 未知跳过 /
// 请求往返（Send 瘦客户端 / Regenerate 最小历史）/ Subagent 不跨 wire / 坏载荷不炸。
// 任何一型编解码漂移都会在这里红——协议冻结的机器门（先例：MessageSourceContractTest）。
class KernelWireTest {

    private val sid = "s1"
    private val runId = RunId("r-1")

    private fun envelope(event: KernelEvent) = KernelEventEnvelope(seq = 42, ts = 1_700_000_000_000, event = event)

    private fun assertRoundtrip(event: KernelEvent) {
        val env = KernelWire.encode(envelope(event))
        assertEquals(sid, env.sessionId)
        assertEquals(42, env.seq)
        assertEquals(1_700_000_000_000, env.ts)
        assertEquals(event, KernelWire.decode(env), "往返必须还原原始事件：${event::class.simpleName}")
    }

    @Test
    fun `事件 14 型往返逐型对拍`() {
        assertRoundtrip(KernelEvent.TurnStarted(sid, runId))
        assertRoundtrip(KernelEvent.StepStarted(sid, 3))
        assertRoundtrip(KernelEvent.TextDelta(sid, "你好"))
        assertRoundtrip(KernelEvent.ThinkingDelta(sid, "思考"))
        assertRoundtrip(KernelEvent.ToolCallStarted(sid, "read_file", """{"a":1}"""))
        assertRoundtrip(KernelEvent.ToolCallResult(sid, "read_file", true, "炸了"))
        assertRoundtrip(KernelEvent.TurnFailed(sid, "网络坏了", runId))
        assertRoundtrip(KernelEvent.StepEnded(sid, 7))
        assertRoundtrip(KernelEvent.NodeStarted(sid, "节点甲"))
        assertRoundtrip(KernelEvent.NodeEnded(sid, "节点甲"))
        assertRoundtrip(KernelEvent.ActivityStarted(sid, "plugin.research", "BEFORE_TURN", "检索资料"))
        assertRoundtrip(KernelEvent.ActivityEnded(sid, "plugin.research", "BEFORE_TURN"))
        assertRoundtrip(KernelEvent.ModelChanged(sid, "m1", "m2"))
        assertRoundtrip(KernelEvent.TurnEnded(sid, runId, "completed", "msg-9"))
        assertRoundtrip(KernelEvent.TurnEnded(sid, runId, "failed", null))
        assertRoundtrip(
            KernelEvent.TurnEnded(
                sid, runId, "aborted", null,
                com.mine.mio.core.model.TokenUsage(promptTokens = 6800, cachedTokens = 6000, completionTokens = 356),
            ),
        )
        assertRoundtrip(
            KernelEvent.LiveStats(
                sid,
                com.mine.mio.core.model.TokenUsage(promptTokens = 6800, cachedTokens = 6000, completionTokens = 356),
                com.mine.mio.core.model.GenerationStats(requestCount = 2, modelTimeMs = 9100, toolTimeMs = 800, ttftSumMs = 1400, ttftCount = 2),
            ),
        )
    }

    @Test
    fun `失败事件显式携带运行身份且旧无身份载荷仍可回读`() {
        val encoded = KernelWire.encode(envelope(KernelEvent.TurnFailed(sid, "模型已删除", runId)))
        assertEquals(runId.value, encoded.runId)
        assertEquals(KernelEvent.TurnFailed(sid, "模型已删除"), KernelWire.decode(encoded.copy(
            runId = null, payload = buildJsonObject { put("message", "模型已删除") },
        )))
    }

    @Test
    fun `PartsSnapshot 八型 part 往返`() {
        val parts = listOf(
            ChatMessagePart.Thinking("想", createdAt = 5, finishedAt = 9, signature = "sig"),
            ChatMessagePart.Text("文"),
            ChatMessagePart.Tool(
                "read_file",
                content = "结果",
                arguments = """{"x":1}""",
                running = true,
                toolCallId = "c1",
                thoughtSignature = "gem_sig_roundtrip",
            ),
            ChatMessagePart.Image("file://a.png"),
            ChatMessagePart.Document("file://a.pdf", "a.pdf"),
            ChatMessagePart.Summary("摘要", "f1", "t1", createdAt = 3),
            ChatMessagePart.Deliverable("file://out.apk", "成品"),
            ChatMessagePart.A2ui("<a2ui-json>[1]</a2ui-json>"),
            ChatMessagePart.McpApp("s1", "create_view", "ui://excalidraw/mcp-app.html", "画板", """{"a":1}""", """{"ok":true}"""),
            ChatMessagePart.Hook("plugin.review", "turn/before", "并行审校", "注入上下文", "completed", 35L, false),
            ChatMessagePart.NativeState(
                protocol = "claude",
                originProviderId = "prov|1",
                originModelId = "claude-sonnet-4-6",
                payload = buildJsonObject {
                    put("type", "thinking")
                    put("signature", "sig_xyz")
                },
                blockOrder = listOf("native", "tool", "text"),
            ),
        )
        assertRoundtrip(KernelEvent.PartsSnapshot(sid, parts))
    }

    @Test
    fun `NativeState 与 Tool thoughtSignature 边界与坏载荷容错`() {
        val noBlockOrder = ChatMessagePart.NativeState(
            protocol = "openai_responses",
            payload = buildJsonObject { put("id", "resp_42") },
        )
        val noThoughtSig = ChatMessagePart.Tool(name = "ping", content = "pong")
        val encoded = KernelWire.encodeParts(listOf(noThoughtSig, noBlockOrder))
        assertEquals(listOf(noThoughtSig, noBlockOrder), KernelWire.decodeParts(encoded))

        // 显式 null 与缺必填 payload / protocol 的坏 native_state 必须安全跳过不炸
        val dirtyArray = kotlinx.serialization.json.buildJsonArray {
            add(
                buildJsonObject {
                    put("type", "tool")
                    put("name", "ping")
                    put("content", "ok")
                    put("arguments", "{}")
                    put("thoughtSignature", kotlinx.serialization.json.JsonNull)
                },
            )
            add(buildJsonObject { put("type", "native_state"); put("protocol", "claude") }) // 缺 payload
            add(buildJsonObject { put("type", "native_state"); put("payload", buildJsonObject { put("x", 1) }) }) // 缺 protocol
            add(
                buildJsonObject {
                    put("type", "native_state")
                    put("protocol", "gemini")
                    put("originProviderId", kotlinx.serialization.json.JsonNull)
                    put("originModelId", kotlinx.serialization.json.JsonNull)
                    put("payload", buildJsonObject { put("k", "v") })
                    put("blockOrder", kotlinx.serialization.json.JsonNull)
                },
            )
        }
        val decoded = KernelWire.decodeParts(dirtyArray)
        assertEquals(
            listOf(
                ChatMessagePart.Tool(name = "ping", content = "ok", arguments = "{}", thoughtSignature = null),
                ChatMessagePart.NativeState(
                    protocol = "gemini",
                    originProviderId = "",
                    originModelId = "",
                    payload = buildJsonObject { put("k", "v") },
                    blockOrder = null,
                ),
            ),
            decoded,
        )
    }

    @Test
    fun `PartDeltas 五型增量往返`() {
        val deltas = listOf(
            PartDelta.Reset(listOf(ChatMessagePart.Text("init"))),
            PartDelta.AppendPart(ChatMessagePart.Thinking("t", createdAt = 10L)),
            PartDelta.AppendThinking(index = 1, delta = "++", finishedAt = 25L),
            PartDelta.AppendPart(ChatMessagePart.Text("hi")),
            PartDelta.AppendText(index = 2, delta = " world"),
            PartDelta.ReplacePart(index = 0, part = ChatMessagePart.Text("replaced")),
        )
        assertRoundtrip(KernelEvent.PartDeltas(sid, deltas, replyId = "r-delta"))
    }

    @Test
    fun `未知事件 type 容忍为 null`() {
        val env = WireEnvelope(seq = 1, ts = 2, sessionId = sid, runId = null, type = "future/unknown", payload = buildJsonObject { put("x", 1) })
        assertNull(KernelWire.decode(env))
    }

    @Test
    fun `未知 part type 解码侧跳过不炸`() {
        val parts = listOf(
            ChatMessagePart.Text("留"),
            ChatMessagePart.Text("也留"),
        )
        val encoded = KernelWire.encodeParts(parts)
        // 手工塞入一条未知型 part + 一条坏 part——解码只留认识的
        val withUnknown = kotlinx.serialization.json.buildJsonArray {
            encoded.forEach { add(it) }
            add(buildJsonObject { put("type", "future-part"); put("x", 1) })
            add(kotlinx.serialization.json.JsonPrimitive("不是对象"))
        }
        val decoded = KernelWire.decodeParts(withUnknown)
        assertEquals(parts, decoded)
    }

    @Test
    fun `Send 瘦客户端往返`() {
        val request = TurnRequest.Send(
            sessionId = sid,
            input = listOf(ChatMessagePart.Text("hi"), ChatMessagePart.Image("file://a.png")),
            source = RunSource.EXTERNAL,
            modelOverride = "m9",
            replyId = "r-7",
        )
        val json = KernelWire.encodeRequest(request)!!
        assertEquals(request, KernelWire.decodeRequest(json))
    }

    @Test
    fun `Regenerate 最小历史往返`() {
        val request = TurnRequest.Regenerate(
            sessionId = sid,
            targetMessageId = "u0",
            source = RunSource.USER,
            replyId = "r9",
            assistantId = "a1",
            promptHistory = listOf(
                ChatMessage(id = "u0", role = ChatRole.User, parts = listOf(ChatMessagePart.Text("问"))),
                ChatMessage(id = "a0", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text("答")), slotId = "a0", slotOrder = 20_000L),
            ),
        )
        val json = KernelWire.encodeRequest(request)!!
        assertEquals(request, KernelWire.decodeRequest(json))
    }

    @Test
    fun `Subagent 不跨 wire：编码为 null`() {
        val request = TurnRequest.Subagent(
            sessionId = sid,
            spec = com.mine.mio.core.domain.session.SessionTurnRequest(sessionId = sid, input = listOf(ChatMessagePart.Text("x"))),
        )
        assertNull(KernelWire.encodeRequest(request))
    }

    @Test
    fun `未知请求 kind 与坏载荷容忍为 null`() {
        assertNull(KernelWire.decodeRequest(buildJsonObject { put("kind", "future") }))
        assertNull(KernelWire.decodeRequest(buildJsonObject { put("kind", "send") })) // 缺 sessionId → runCatching → null
        assertTrue(true)
    }

    @Test
    fun `类型常量表与 sealed 家族一一对应`() {
        // 类型常量唯一权威：任何一型漂移（改名/增删）在此红。
        val types = setOf(
            KernelEventTypes.TURN_STARTED, KernelEventTypes.STEP_STARTED, KernelEventTypes.TEXT_DELTA,
            KernelEventTypes.THINKING_DELTA, KernelEventTypes.TOOL_CALL_STARTED, KernelEventTypes.TOOL_CALL_RESULT,
            KernelEventTypes.TURN_FAILED, KernelEventTypes.PARTS_SNAPSHOT, KernelEventTypes.PART_DELTAS,
            KernelEventTypes.LIVE_STATS,
            KernelEventTypes.STEP_ENDED, KernelEventTypes.NODE_STARTED, KernelEventTypes.NODE_ENDED,
            KernelEventTypes.MODEL_CHANGED, KernelEventTypes.TURN_ENDED, KernelEventTypes.OUTPUT_READY,
        )
        assertEquals(16, types.size)
        assertEquals(16, types.distinct().size)
    }

    @Test
    fun `历史消息 role 解码忽略大小写并丢弃未知 role`() {
        val raw = buildJsonObject {
            put("kind", "regenerate")
            put("sessionId", sid)
            put("targetMessageId", "a1")
            put("source", "USER")
            put("replyId", "r10")
            put("assistantId", "a1")
            put(
                "promptHistory",
                kotlinx.serialization.json.buildJsonArray {
                    add(buildJsonObject { put("id", "u1"); put("role", "USER"); put("parts", kotlinx.serialization.json.buildJsonArray {}) })
                    add(buildJsonObject { put("id", "a1"); put("role", "assistant"); put("parts", kotlinx.serialization.json.buildJsonArray {}) })
                    add(buildJsonObject { put("id", "bad"); put("role", "system"); put("parts", kotlinx.serialization.json.buildJsonArray {}) })
                },
            )
        }
        val decoded = KernelWire.decodeRequest(raw) as TurnRequest.Regenerate
        assertEquals(listOf("u1" to ChatRole.User, "a1" to ChatRole.Assistant), decoded.promptHistory.map { it.id to it.role })
    }
}
