package com.mine.minechat.core.kernel.wire.agui

import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.kernel.KernelEvent
import com.mine.minechat.core.kernel.KernelEventEnvelope
import com.mine.minechat.core.kernel.RunId
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.TokenUsage
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// AG-UI 方言桥契约门（方案 §4.1）：逐内核型 → 期望事件序列（方案 §3.2 映射表即期望值）/
// 括号配对 / usage 会计翻译 / 无头事实丢弃 / failed 去重 / 入向 RunAgentInput 宽容解析。
// 映射漂移在此红——方言冻结的机器门（先例：KernelWireTest）。
class AguiWireTest {

    private val sid = "s1"
    private val runId = RunId("r-1")

    private fun env(event: KernelEvent, seq: Long = 42) =
        KernelEventEnvelope(seq = seq, ts = 1_700_000_000_000, event = event)

    private fun types(events: List<kotlinx.serialization.json.JsonObject>) =
        events.map { it.getValue("type").jsonPrimitive.content }

    private fun objOf(vararg pairs: Pair<String, Any?>) = buildJsonObject {
        pairs.forEach { (k, v) ->
            when (v) {
                null -> Unit
                is String -> put(k, v)
                is Int -> put(k, v)
                is Long -> put(k, v)
                is Boolean -> put(k, v)
                else -> error("测试工具不支持的类型：$k")
            }
        }
    }

    // ---- 出向映射 ----

    @Test
    fun `文本流括号合成_首片前START_收口END_终结RUN_FINISHED`() {
        var st = AguiWire.State()
        var out = emptyList<kotlinx.serialization.json.JsonObject>()
        AguiWire.translate(env(KernelEvent.TurnStarted(sid, runId)), st).let { out += it.events; st = it.state }
        AguiWire.translate(env(KernelEvent.TextDelta(sid, "你好")), st).let { out += it.events; st = it.state }
        AguiWire.translate(env(KernelEvent.TextDelta(sid, "世界")), st).let { out += it.events; st = it.state }
        AguiWire.translate(
            env(KernelEvent.TurnEnded(sid, runId, "completed", "m9")),
            st,
        ).let { out += it.events; st = it.state }

        assertEquals(
            listOf(
                AguiEventTypes.RUN_STARTED, AguiEventTypes.TEXT_MESSAGE_START,
                AguiEventTypes.TEXT_MESSAGE_CONTENT, AguiEventTypes.TEXT_MESSAGE_CONTENT,
                AguiEventTypes.TEXT_MESSAGE_END, AguiEventTypes.RUN_FINISHED,
            ),
            types(out),
        )
        // messageId 稳定：同 run 同一 id；终结后状态清账（下一条 run 无头中间事实应被丢弃）
        out.filter { it.getValue("type").jsonPrimitive.content.startsWith("TEXT_MESSAGE") }
            .forEach { assertEquals("r-1/text", it["messageId"]?.jsonPrimitive?.content) }
        assertEquals(AguiWire.State(), st)
        assertTrue(AguiWire.translate(env(KernelEvent.TextDelta(sid, "x")), st).events.isEmpty())
    }

    @Test
    fun `思考与工具流括号合成_ARGS整段随END`() {
        var st = AguiWire.State()
        var out = emptyList<kotlinx.serialization.json.JsonObject>()
        AguiWire.translate(env(KernelEvent.TurnStarted(sid, runId)), st).let { out += it.events; st = it.state }
        AguiWire.translate(env(KernelEvent.ThinkingDelta(sid, "想")), st).let { out += it.events; st = it.state }
        AguiWire.translate(env(KernelEvent.ToolCallStarted(sid, "read_file", """{"p":"a"}""")), st)
            .let { out += it.events; st = it.state }
        AguiWire.translate(env(KernelEvent.ToolCallResult(sid, "read_file", false, "内容")), st)
            .let { out += it.events; st = it.state }
        AguiWire.translate(env(KernelEvent.TurnEnded(sid, runId, "completed", null)), st)
            .let { out += it.events; st = it.state }

        assertEquals(
            listOf(
                AguiEventTypes.RUN_STARTED, AguiEventTypes.REASONING_START, AguiEventTypes.REASONING_CONTENT,
                AguiEventTypes.TOOL_CALL_START, AguiEventTypes.TOOL_CALL_ARGS, AguiEventTypes.TOOL_CALL_END,
                AguiEventTypes.TOOL_CALL_RESULT, AguiEventTypes.REASONING_END, AguiEventTypes.RUN_FINISHED,
            ),
            types(out),
        )
        val result = out.first { it.getValue("type").jsonPrimitive.content == AguiEventTypes.TOOL_CALL_RESULT }
        assertEquals("r-1/tool/read_file", result["toolCallId"]?.jsonPrimitive?.content)
        assertEquals("内容", result["content"]?.jsonPrimitive?.content)
        assertNull(result["isError"])
    }

    @Test
    fun `取消显式outcome_成功缺省`() {
        var st = AguiWire.State()
        val success = AguiWire.translate(env(KernelEvent.TurnStarted(sid, runId)), st)
        val cancelled = AguiWire.translate(
            env(KernelEvent.TurnEnded(sid, runId, "aborted", null)),
            success.state,
        )
        assertEquals(listOf(AguiEventTypes.RUN_STARTED), types(success.events))
        val finished = cancelled.events.single()
        assertEquals(AguiEventTypes.RUN_FINISHED, finished.getValue("type").jsonPrimitive.content)
        assertEquals("cancelled", finished["outcome"]?.jsonPrimitive?.content)
        assertNull(finished["usage"])
    }

    @Test
    fun `failed去重_TurnFailed与TurnEnded失败只发一条RUN_ERROR`() {
        var st = AguiWire.State()
        var out = emptyList<kotlinx.serialization.json.JsonObject>()
        AguiWire.translate(env(KernelEvent.TurnStarted(sid, runId)), st).let { out += it.events; st = it.state }
        AguiWire.translate(env(KernelEvent.TurnFailed(sid, "网络坏了")), st).let { out += it.events; st = it.state }
        AguiWire.translate(env(KernelEvent.TurnEnded(sid, runId, "failed", null)), st).let { out += it.events; st = it.state }

        assertEquals(1, out.count { it.getValue("type").jsonPrimitive.content == AguiEventTypes.RUN_ERROR })
        assertEquals(
            listOf(AguiEventTypes.RUN_STARTED, AguiEventTypes.RUN_ERROR),
            types(out),
        )
        // 双发终局后状态清账：seenRunError 也复位
        assertEquals(AguiWire.State(), st)
    }

    @Test
    fun `无前序TurnFailed的失败在终局补发RUN_ERROR`() {
        var st = AguiWire.State()
        AguiWire.translate(env(KernelEvent.TurnStarted(sid, runId)), st).let { st = it.state }
        val t = AguiWire.translate(env(KernelEvent.TurnEnded(sid, runId, "failed", null)), st)
        assertEquals(listOf(AguiEventTypes.RUN_ERROR), types(t.events))
    }

    @Test
    fun `usage会计翻译_cached子集_total桥内计算_reasoning缺席不编零`() {
        val usage = TokenUsage(promptTokens = 6800, cachedTokens = 6000, completionTokens = 356)
        var st = AguiWire.State()
        AguiWire.translate(env(KernelEvent.TurnStarted(sid, runId)), st).let { st = it.state }
        val t = AguiWire.translate(env(KernelEvent.TurnEnded(sid, runId, "completed", null, usage)), st)
        val u = t.events.single()["usage"]!!.jsonObject
        assertEquals(6800, u["inputTokens"]!!.jsonPrimitive.intOrNull)
        assertEquals(356, u["outputTokens"]!!.jsonPrimitive.intOrNull)
        assertEquals(6000, u["cachedInputTokens"]!!.jsonPrimitive.intOrNull)
        assertEquals(7156, u["totalTokens"]!!.jsonPrimitive.intOrNull)
        assertNull(u["reasoningTokens"])
    }

    @Test
    fun `step事件直映_带openRun守卫`() {
        var st = AguiWire.State()
        st = AguiWire.translate(env(KernelEvent.StepStarted(sid, 2)), st).state
        assertTrue(AguiWire.translate(env(KernelEvent.StepStarted(sid, 2)), st).events.isEmpty(), "无 open run 的 step 事实丢弃")
        st = AguiWire.translate(env(KernelEvent.TurnStarted(sid, runId)), st).state
        assertEquals(
            listOf(AguiEventTypes.STEP_STARTED),
            types(AguiWire.translate(env(KernelEvent.StepStarted(sid, 2)), st).events),
        )
        assertEquals(
            listOf(AguiEventTypes.STEP_FINISHED),
            types(AguiWire.translate(env(KernelEvent.StepEnded(sid, 2)), st).events),
        )
    }

    @Test
    fun `无头终局与无头中间事实丢弃_热订阅接续纪律`() {
        val fresh = AguiWire.State()
        assertTrue(AguiWire.translate(env(KernelEvent.TextDelta(sid, "x")), fresh).events.isEmpty())
        assertTrue(AguiWire.translate(env(KernelEvent.TurnEnded(sid, runId, "completed", null)), fresh).events.isEmpty())
        assertTrue(AguiWire.translate(env(KernelEvent.TurnEnded(sid, runId, "aborted", null)), fresh).events.isEmpty())
    }

    @Test
    fun `不映射的内核事实零翻译且状态不动`() {
        var st = AguiWire.State()
        st = AguiWire.translate(env(KernelEvent.TurnStarted(sid, runId)), st).state
        listOf<KernelEvent>(
            KernelEvent.PartsSnapshot(sid, listOf(ChatMessagePart.Text("x"))),
            KernelEvent.LiveStats(sid, TokenUsage(), GenerationStats()),
            KernelEvent.NodeStarted(sid, "节点甲"),
            KernelEvent.NodeEnded(sid, "节点甲"),
            KernelEvent.ModelChanged(sid, "m1", "m2"),
        ).forEach { e ->
            val t = AguiWire.translate(env(e), st)
            assertTrue(t.events.isEmpty(), "${e::class.simpleName} 应零翻译")
            assertEquals(st, t.state, "${e::class.simpleName} 不应动状态")
        }
    }

    // ---- 入向 RunAgentInput ----

    @Test
    fun `parseRunInput_取最后一条user消息_映射EXTERNAL源`() {
        val json = buildJsonObject {
            put("threadId", sid)
            put("messages", kotlinx.serialization.json.buildJsonArray {
                add(objOf("id" to "m1", "role" to "user", "content" to "旧问题"))
                add(objOf("id" to "m2", "role" to "assistant", "content" to "旧回答"))
                add(objOf("id" to "m3", "role" to "user", "content" to "新问题"))
            })
        }
        val request = AguiWire.parseRunInput(json)
        assertEquals(
            TurnRequest.Send(sessionId = sid, input = listOf(ChatMessagePart.Text("新问题")), source = RunSource.EXTERNAL),
            request,
        )
    }

    @Test
    fun `parseRunInput_垃圾形状容忍为null`() {
        assertNull(AguiWire.parseRunInput(buildJsonObject { put("threadId", sid) })) // 缺 messages
        assertNull(AguiWire.parseRunInput(buildJsonObject { put("threadId", sid); put("messages", kotlinx.serialization.json.buildJsonArray { }) })) // 空
        assertNull(AguiWire.parseRunInput(buildJsonObject { put("messages", kotlinx.serialization.json.buildJsonArray { }) })) // 缺 threadId
        assertNull(
            AguiWire.parseRunInput(
                buildJsonObject {
                    put("threadId", sid)
                    put("messages", kotlinx.serialization.json.buildJsonArray {
                        add(objOf("id" to "m1", "role" to "user", "content" to "  "))
                    })
                },
            ),
        ) // 空白内容
    }

    // ---- 流级断言：一次完整流的首尾与括号配对 ----

    @Test
    fun `完整流首尾纪律_首事件RUN_STARTED_终结唯一_括号全配对`() {
        var st = AguiWire.State()
        val out = mutableListOf<kotlinx.serialization.json.JsonObject>()
        fun feed(e: KernelEvent) {
            AguiWire.translate(env(e), st).let { out += it.events; st = it.state }
        }
        feed(KernelEvent.TurnStarted(sid, runId))
        feed(KernelEvent.StepStarted(sid, 1))
        feed(KernelEvent.TextDelta(sid, "正文"))
        feed(KernelEvent.ThinkingDelta(sid, "思考"))
        feed(KernelEvent.ToolCallStarted(sid, "search", "{}"))
        feed(KernelEvent.ToolCallResult(sid, "search", true, "炸了"))
        feed(KernelEvent.StepEnded(sid, 1))
        feed(KernelEvent.TurnEnded(sid, runId, "completed", null, TokenUsage(promptTokens = 10, completionTokens = 5)))

        val all = types(out)
        assertEquals(AguiEventTypes.RUN_STARTED, all.first())
        assertTrue(all.last() == AguiEventTypes.RUN_FINISHED)
        assertEquals(1, out.count { it.getValue("type").jsonPrimitive.content == AguiEventTypes.RUN_FINISHED })
        // 括号配对：每 START 有 END；CONTENT 恒在 START 之后
        listOf(
            AguiEventTypes.TEXT_MESSAGE_START to AguiEventTypes.TEXT_MESSAGE_END,
            AguiEventTypes.REASONING_START to AguiEventTypes.REASONING_END,
            AguiEventTypes.TOOL_CALL_START to AguiEventTypes.TOOL_CALL_END,
        ).forEach { (start, end) ->
            assertEquals(all.count { it == start }, all.count { it == end }, "$start/$end 必须配对")
        }
        assertEquals(listOf("r-1", "r-1"), out.filter { it.getValue("type").jsonPrimitive.content.startsWith("RUN_") }
            .map { it["runId"]?.jsonPrimitive?.content })
    }
}
