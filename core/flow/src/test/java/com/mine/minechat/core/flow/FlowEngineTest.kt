package com.mine.minechat.core.flow

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowHistory
import com.mine.minechat.core.model.FlowNode
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 引擎全链 headless 测试：验证器 + 链调度 + 传递统一律 + 登记簿宏 + 历史策略 + 节点事件；协作执行注入 fake（纯 JVM）。
class FlowEngineTest {

    private class RecordingListener : AgentLoopListener {
        val nodes = mutableListOf<String>()
        override fun onNodeStarted(name: String) { nodes.add("start:$name") }
        override fun onNodeEnded(name: String) { nodes.add("end:$name") }
    }

    // fake 协作：产出 = 「节点名收到:输入」。
    private class FakeCollab(val finalCalls: MutableList<String>) : FlowCollabRunner {
        override suspend fun run(
            node: FlowNode,
            history: List<ChatMessage>,
            input: String?,
            isFinal: Boolean,
            routeHint: String?,
            listener: AgentLoopListener,
            infoResults: List<com.mine.minechat.core.model.FlowTaskExecution>,
        ): String {
            if (isFinal) finalCalls.add(node.name)
            return "[${node.name}收到:$input|历史${history.size}条]"
        }
    }

    private fun message(text: String) =
        ChatMessage(id = "m$text", role = ChatRole.User, parts = listOf(ChatMessagePart.Text(text)))

    private fun historyStub(size: Int) = FlowHistorySource { _, strategy, _ ->
        if (strategy == FlowHistory.NONE) emptyList() else List(size) { message("h$it") }
    }

    private fun graph(
        vararg nodes: FlowNode,
        chain: Boolean = true,
        edges: List<Pair<String, String>> = emptyList(),
    ): FlowGraph {
        val list = nodes.toList()
        val edgePairs = if (chain && list.isNotEmpty()) {
            buildList {
                add(FLOW_START to list.first().id)
                list.zipWithNext().forEach { (a, b) -> add(a.id to b.id) }
                add(list.last().id to FLOW_END) // 终局边（M3：显式「最终输出」）
                edges.forEach { add(it) }
            }
        } else {
            edges
        }
        return FlowGraph(
            id = "f1", name = "测试图",
            nodes = list,
            edges = edgePairs.map { com.mine.minechat.core.model.FlowEdge(it.first, it.second) },
        )
    }

    private fun node(id: String, name: String = id, history: FlowHistory = FlowHistory.NONE, input: String? = null, presetId: String = "") =
        FlowNode(id = id, name = name, presetId = presetId, history = history, input = input)

    @Test
    fun `顺序链全链跑通——传递统一律与登记簿`() = runTest {
        val finalCalls = mutableListOf<String>()
        val engine = FlowEngine(collab = FakeCollab(finalCalls), historySource = historyStub(5))
        val listener = RecordingListener()
        val g = graph(
            node("a", presetId = "p-第一步"),
            node("b"),
            node("c", history = FlowHistory.FULL),
        )
        val out = engine.execute(g, sessionId = "s1", userInput = "用户问题", listener = listener)

        // 终节点产出是最终输出
        assertTrue(out.startsWith("[c收到:"), "终节点产出应为最终输出：$out")
        // 传递统一律：b 的输入 = a 的收口产出
        assertTrue(out.contains("[a收到:用户问题|历史0条]"), "上游产出应沿链传递：$out")
        // 登记簿宏展开的正确性由独立测试覆盖（fake 协作不消费 input 宏）
        assertEquals(listOf("c"), finalCalls, "只有终节点标 isFinal（落库只此一次）")
        assertEquals(
            listOf("start:a", "end:a", "start:b", "end:b", "start:c", "end:c"),
            listener.nodes,
            "节点事件序 = 链序",
        )
    }

    @Test
    fun `宏展开——node 引用登记簿与 flow input`() = runTest {
        val engine = FlowEngine(collab = FakeCollab(mutableListOf()), historySource = historyStub(0))
        val ledger = mapOf("第一步" to "要点甲乙丙")
        assertEquals(
            "先看 要点甲乙丙 再答 用户问题",
            engine.expandFlowMacros("先看 {{node.第一步.output}} 再答 {{flow.input}}", ledger, "用户问题"),
        )
        // 未命中原样保留可见（ST 宏同款语义）
        assertEquals(
            "没跑过：{{node.不存在.output}}",
            engine.expandFlowMacros("没跑过：{{node.不存在.output}}", ledger, null),
        )
    }

    @Test
    fun `自定义输入槽覆盖默认信物`() = runTest {
        val finalCalls = mutableListOf<String>()
        val engine = FlowEngine(collab = FakeCollab(finalCalls), historySource = historyStub(0))
        val g = graph(
            node("a"),
            node("b", input = "固定指令：{{flow.input}}"),
        )
        val out = engine.execute(g, sessionId = "s1", userInput = "用户问题", listener = RecordingListener())
        assertTrue(out.contains("固定指令：用户问题"), "自定义输入槽应展开宏并覆盖上游信物：$out")
    }

    @Test
    fun `历史策略 NONE 与 FULL 都进了协作请求`() = runTest {
        val histories = mutableListOf<Int>()
        val collab = FlowCollabRunner { _, history, _, _, _, _, _ -> histories.add(history.size); "ok" }
        val engine = FlowEngine(collab = collab, historySource = historyStub(5))
        engine.execute(
            graph(node("a"), node("b", history = FlowHistory.FULL)),
            sessionId = "s1", userInput = "x", listener = RecordingListener(),
        )
        assertEquals(listOf(0, 5), histories, "NONE 节点 0 条历史，FULL 节点取全量")
    }

    // 分支执行：fake 协作按节点名给产出。
    private fun branchEngine(
        outputs: Map<String, String>, visited: MutableList<String>,
        onProgress: suspend (com.mine.minechat.core.model.FlowNodeProgress) -> Unit = {},
    ) = FlowEngine(
        collab = FlowCollabRunner { node, _, _, _, _, _, _ ->
            visited.add(node.name)
            outputs.getValue(node.name)
        },
        historySource = historyStub(0),
        onProgress = onProgress,
    )

    private fun branchGraph() = FlowGraph(
        id = "f", name = "分支图",
        nodes = listOf(node("a", name = "甲"), node("b", name = "乙"), node("c", name = "丙")),
        edges = listOf(
            FlowEdge(FLOW_START, "a"),
            FlowEdge("a", "b", route = "走乙"),
            FlowEdge("a", "c"),
            FlowEdge("b", FLOW_END),
            FlowEdge("c", FLOW_END),
        ),
    )

    @Test
    fun `分支——ROUTE 标记剥离后进登记簿`() = runTest {
        // 验证登记簿存的是剥离 ROUTE 后的产出（经下游输入槽宏引用可见）
        val inputs = mutableListOf<String>()
        val engine = FlowEngine(
            collab = FlowCollabRunner { _, _, input, _, _, _, _ ->
                inputs.add(input.orEmpty())
                if (inputs.size == 1) "答案甲\n[ROUTE:走乙]" else "答案乙"
            },
            historySource = historyStub(0),
        )
        val g = FlowGraph(
            id = "f", name = "t",
            nodes = listOf(node("a", name = "甲"), node("b", name = "乙", input = "引用：{{node.甲.output}}")),
            edges = listOf(
                FlowEdge(FLOW_START, "a"),
                FlowEdge("a", "b", route = "走乙"),
                FlowEdge("b", FLOW_END),
            ),
        )
        engine.execute(g, "s1", "问", RecordingListener())
        assertTrue(inputs[1].contains("引用：答案甲"), "登记簿/宏应拿到剥离 ROUTE 后的产出：${inputs[1]}")
        assertTrue(!inputs[1].contains("ROUTE"), "ROUTE 标记不得泄漏进下游输入：${inputs[1]}")
    }

    @Test
    fun `分支——路由指令独立传参且带标签清单`() = runTest {
        val hints = mutableListOf<String?>()
        val engine = FlowEngine(
            collab = FlowCollabRunner { _, _, _, _, routeHint, _, _ ->
                hints.add(routeHint)
                if (hints.size == 1) "答案甲 [ROUTE:走乙]" else "答案乙"
            },
            historySource = historyStub(0),
        )
        engine.execute(branchGraph(), "s1", "问", RecordingListener())
        assertTrue(
            hints.first()?.let { it.contains("【分支路由】") && it.contains("走乙") } == true,
            "分支节点应收到含标签清单的路由指令：${hints.first()}",
        )
        assertNull(hints[1], "非分支节点不收路由指令")
    }

    @Test
    fun `分支——标记命中走标签边（全角冒号容忍）`() = runTest {
        val visited = mutableListOf<String>()
        val transitions = mutableListOf<com.mine.minechat.core.model.FlowNodeProgress>()
        val engine = branchEngine(mapOf("甲" to "答案甲 [ROUTE：走乙]", "乙" to "答案乙", "丙" to "答案丙"), visited) {
            transitions += it
        }
        val out = engine.execute(branchGraph(), "s1", "问", RecordingListener())
        assertEquals(listOf("甲", "乙"), visited, "全角冒号标记应命中「走乙」边")
        assertEquals(com.mine.minechat.core.model.FlowNodeProgress("a", com.mine.minechat.core.model.FlowNodePhase.ROUTED,
            nextNodeId = "b", routeLabel = "走乙"), transitions[1])
        assertEquals("b", transitions[2].nodeId)
        assertEquals("答案乙", out)
    }

    @Test
    fun `分支——无标记回落默认边`() = runTest {
        val visited = mutableListOf<String>()
        val engine = branchEngine(mapOf("甲" to "答案甲没给标记", "乙" to "答案乙", "丙" to "答案丙"), visited)
        val out = engine.execute(branchGraph(), "s1", "问", RecordingListener())
        assertEquals(listOf("甲", "丙"), visited, "无标记产出应回落默认边（a→c 空标签）")
        assertEquals("答案丙", out)
    }

    @Test
    fun `分支——无标记且无默认边即可读失败`() {
        val g = FlowGraph(
            id = "f", name = "t",
            nodes = listOf(node("a", name = "甲"), node("b", name = "乙"), node("c", name = "丙")),
            edges = listOf(
                FlowEdge(FLOW_START, "a"),
                FlowEdge("a", "b", route = "走乙"),
                FlowEdge("a", "c", route = "走丙"),
                FlowEdge("b", FLOW_END),
                FlowEdge("c", FLOW_END),
            ),
        )
        val engine = branchEngine(mapOf("甲" to "没给标记"), visited = mutableListOf())
        val e = assertThrows(FlowExecutionException::class.java) {
            kotlinx.coroutines.runBlocking { engine.execute(g, "s1", "问", RecordingListener()) }
        }
        assertTrue(e.message!!.contains("分支"), "失败文案应点名分支路由：${e.message}")
    }
}
