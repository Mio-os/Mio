package com.mine.minechat.core.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * FlowGraph 整包 JSON 往返（#65 M0）：payload 单列存取的编解码契约——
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
                    id = "n1",
                    name = "抽取要点",
                    x = 120f,
                    y = 240f,
                    promptTemplate = "把 {{user}} 的对话提炼成事实",
                    historyStrategy = FlowHistoryStrategy.RECENT,
                    recentTurns = 3,
                    modelOverride = "m-fast",
                    routes = listOf("够了", "不够"),
                ),
                FlowNode(id = "n2", name = "写入", type = FlowNodeType.TOOL, x = 40f, y = 400f, toolName = "memory_write"),
            ),
            edges = listOf(
                FlowEdge(from = FLOW_START, to = "n1"),
                FlowEdge(from = "n1", to = "n2", kind = FlowEdgeKind.TAG, tag = "够了"),
                FlowEdge(from = "n1", to = "n1", kind = FlowEdgeKind.DEFAULT),
            ),
        )
        val back = json.decodeFromString(FlowGraph.serializer(), json.encodeToString(FlowGraph.serializer(), g))
        assertEquals(g, back)
        assertEquals(120f, back.nodes.first().x, "画布坐标（M4）必须往返不丢")
    }

    @Test
    fun `出厂默认往返等价`() {
        val g = FlowGraph(id = "f2", name = "空图")
        val back = json.decodeFromString(FlowGraph.serializer(), json.encodeToString(FlowGraph.serializer(), g))
        assertEquals(g, back)
        assertTrue(back.nodes.isEmpty() && back.edges.isEmpty())
        assertEquals(FlowHistoryStrategy.NONE, FlowNode(id = "x", name = "x").historyStrategy, "节点默认 NONE（D3 隔离）")
    }

    @Test
    fun `未知字段容忍旧载荷可读`() {
        val legacy = """{"id":"f3","name":"旧图","futureKey":123}"""
        val back = json.decodeFromString(FlowGraph.serializer(), legacy)
        assertEquals("f3", back.id)
        assertEquals("旧图", back.name)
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
