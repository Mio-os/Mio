package com.mine.minechat.core.flow

import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * #65 装配期验证（M2 分支规则 + M3「最终输出」结构规则）+ 旧图归一化。
 * 引擎执行链的行为测试住 FlowEngineTest——本文件只管「装配期该拒什么」。
 */
class FlowGraphRulesTest {

    private fun node(id: String, name: String = id) = FlowNode(id = id, name = name)

    private fun g(vararg nodes: FlowNode, edges: List<FlowEdge>) =
        FlowGraph(id = "f", name = "t", nodes = nodes.toList(), edges = edges)

    @Test
    fun `空图拒收`() {
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(FlowGraph(id = "f", name = "空"))
        }
    }

    @Test
    fun `验证器——环与孤岛与分支规则`() {
        // 环：a→b→a（无终局边）
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(
                g(node("a"), node("b"), edges = listOf(FlowEdge(FLOW_START, "a"), FlowEdge("a", "b"), FlowEdge("b", "a"))),
            )
        }
        // 孤岛：孤儿有出入边但起点到不了
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(
                g(
                    node("a"), node("孤儿"),
                    edges = listOf(FlowEdge(FLOW_START, "a"), FlowEdge("a", FLOW_END), FlowEdge("孤儿", FLOW_END)),
                ),
            )
        }
        // 分支：多条**无标签**出边 = 多条默认边，拒收
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(
                g(
                    node("a"), node("b"), node("c"),
                    edges = listOf(
                        FlowEdge(FLOW_START, "a"), FlowEdge("a", "b"), FlowEdge("a", "c"),
                        FlowEdge("b", FLOW_END), FlowEdge("c", FLOW_END),
                    ),
                ),
            )
        }
        // 标签重复拒收
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(
                g(
                    node("a"), node("b"), node("c"),
                    edges = listOf(
                        FlowEdge(FLOW_START, "a"), FlowEdge("a", "b", route = "同"), FlowEdge("a", "c", route = "同"),
                        FlowEdge("b", FLOW_END), FlowEdge("c", FLOW_END),
                    ),
                ),
            )
        }
        // 带标签分支 + 默认边 = 合法
        FlowGraphValidator.validate(
            g(
                node("a"), node("b"), node("c"),
                edges = listOf(
                    FlowEdge(FLOW_START, "a"), FlowEdge("a", "b", route = "走b"), FlowEdge("a", "c"),
                    FlowEdge("b", FLOW_END), FlowEdge("c", FLOW_END),
                ),
            ),
        )
    }

    @Test
    fun `验证器——最终输出的结构规则`() {
        // 终局边带标签 = 歧义，拒收
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(
                g(node("a"), edges = listOf(FlowEdge(FLOW_START, "a"), FlowEdge("a", FLOW_END, route = "结束"))),
            )
        }
        // 终局边必须是唯一出口
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(
                g(
                    node("a"), node("b"),
                    edges = listOf(FlowEdge(FLOW_START, "a"), FlowEdge("a", "b"), FlowEdge("a", FLOW_END), FlowEdge("b", FLOW_END)),
                ),
            )
        }
        // 节点没有出口（旧图未归一化）
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(
                g(node("a"), node("b"), edges = listOf(FlowEdge(FLOW_START, "a"), FlowEdge("a", "b"))),
            )
        }
        // 没有任何终局边
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(
                g(node("a"), edges = listOf(FlowEdge(FLOW_START, "a"), FlowEdge("a", "a"))),
            )
        }
        // END 是保留字，不能做节点 id
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(
                g(node(FLOW_END), edges = listOf(FlowEdge(FLOW_START, FLOW_END), FlowEdge(FLOW_END, FLOW_END))),
            )
        }
        // 边不能离开 END
        assertThrows(FlowValidationException::class.java) {
            FlowGraphValidator.validate(
                g(
                    node("a"),
                    edges = listOf(FlowEdge(FLOW_START, "a"), FlowEdge("a", FLOW_END), FlowEdge(FLOW_END, "a")),
                ),
            )
        }
    }

    @Test
    fun `特殊节点位置——定过之后不随节点移动`() {
        val graph = FlowGraph(
            id = "f", name = "t",
            nodes = listOf(node("a").copy(y = 100f), node("b").copy(y = 300f)),
            edges = listOf(FlowEdge(FLOW_START, "a"), FlowEdge("a", "b"), FlowEdge("b", FLOW_END)),
        )
        val fixed = FlowGraphNormalizer.ensureSpecialPositions(graph)
        assertTrue(fixed.startX != null && fixed.startY != null, "首次归一化应填起点卡坐标")
        assertTrue(fixed.endX != null && fixed.endY != null, "首次归一化应定终局卡坐标")
        // 模拟用户把节点拖到别处：特殊节点坐标已定死，再归一化不得变化
        val moved = fixed.copy(nodes = fixed.nodes.map { it.copy(y = it.y + 600f) })
        val again = FlowGraphNormalizer.ensureSpecialPositions(moved)
        assertEquals(fixed.startX, again.startX)
        assertEquals(fixed.startY, again.startY)
        assertEquals(fixed.endX, again.endX)
        assertEquals(fixed.endY, again.endY)
    }

    @Test
    fun `旧图归一化——补终局边后通过验证且幂等`() {
        val legacy = FlowGraph(
            id = "f", name = "旧图",
            nodes = listOf(node("a"), node("b")),
            edges = listOf(FlowEdge(FLOW_START, "a"), FlowEdge("a", "b")),
        )
        val fixed = FlowGraphNormalizer.ensureEnd(legacy)
        assertTrue(fixed.edges.any { it.from == "b" && it.to == FLOW_END }, "终端节点应补一条终局边")
        FlowGraphValidator.validate(fixed) // 不抛 = 归一化后合法
        assertEquals(fixed, FlowGraphNormalizer.ensureEnd(fixed), "已有终局边时幂等")
    }
}
