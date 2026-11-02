package com.mine.minechat.core.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * FlowGraph 整包 JSON 往返（#65 M1，D13/D15 瘦身后模型）：
 * ① 全键枚举往返不丢；② 出厂默认往返等价；③ 未知字段容忍（模型加键后旧 payload 仍可读）；
 * ④ RunMode.ofColumn 未知/空回退 FREE（D5 保险丝）。
 */
class FlowGraphJsonTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `整包真值往返不丢`() {
        val g = FlowGraph(
            id = "f1",
            name = "资料整理",
            description = "把对话整理进记忆",
            nodes = listOf(
                FlowNode(
                    id = "n1", name = "抽取要点", x = 120f, y = 240f,
                    prompt = "把 {{user}} 的对话提炼成事实：{{node.上游.output}}",
                    history = FlowHistory.RECENT, recentTurns = 3,
                ),
                FlowNode(id = "n2", name = "终答", x = 40f, y = 400f, history = FlowHistory.FULL, input = "自定义：{{flow.input}}"),
            ),
            edges = listOf(FlowEdge(from = FLOW_START, to = "n1"), FlowEdge(from = "n1", to = "n2")),
        )
        val back = json.decodeFromString(FlowGraph.serializer(), json.encodeToString(FlowGraph.serializer(), g))
        assertEquals(g, back)
        assertEquals(FlowHistory.RECENT, back.nodes.first().history, "历史策略（D15 槽2）必须往返不丢")
        assertEquals("自定义：{{flow.input}}", back.nodes.last().input, "输入槽（D15 槽4）必须往返不丢")
    }

    @Test
    fun `出厂默认往返等价`() {
        val g = FlowGraph(id = "f2", name = "空图")
        val back = json.decodeFromString(FlowGraph.serializer(), json.encodeToString(FlowGraph.serializer(), g))
        assertEquals(g, back)
        assertTrue(back.nodes.isEmpty() && back.edges.isEmpty())
        assertEquals(FlowHistory.NONE, FlowNode(id = "x", name = "x").history, "节点默认 NONE（纯管道默认）")
    }

    @Test
    fun `未知字段容忍旧载荷可读`() {
        // D13 瘦身前的旧字段（type/toolName/routes/modelOverride）被忽略，行不丢
        val legacy = """{"id":"f3","name":"旧图","nodes":[{"id":"n1","name":"旧节点","type":"LLM","toolName":"x","routes":["a"],"futureKey":123}],"futureKey":1}"""
        val back = json.decodeFromString(FlowGraph.serializer(), legacy)
        assertEquals("f3", back.id)
        assertEquals(1, back.nodes.size)
        assertEquals(FlowHistory.NONE, back.nodes.first().history)
    }

    @Test
    fun `RunMode 未知回退 FREE`() {
        assertEquals(RunMode.FREE, RunMode.ofColumn(null))
        assertEquals(RunMode.FREE, RunMode.ofColumn(""))
        assertEquals(RunMode.FREE, RunMode.ofColumn("随便什么"))
        assertEquals(RunMode.FLOW, RunMode.ofColumn("flow"), "大小写不敏感")
        assertEquals(RunMode.FREE, RunMode.DEFAULT, "保险丝固定 FREE")
    }
}
