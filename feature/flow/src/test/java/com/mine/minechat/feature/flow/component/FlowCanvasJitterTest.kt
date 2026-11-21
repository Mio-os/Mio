package com.mine.minechat.feature.flow.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class FlowCanvasJitterTest {
    @Test
    fun overlappingPortsKeepFirstEligibleTieAndDistantPointersSkipEdgeValidation() {
        val existing = listOf(FlowEdge("source", "blocked"))
        var edgeReads = 0
        val edges = object : AbstractList<FlowEdge>() {
            override val size = existing.size
            override fun get(index: Int): FlowEdge {
                edgeReads++
                return existing[index]
            }
        }
        val graph = FlowGraph(edges = edges)
        val card = Rect(0f, 0f, 40f, 40f)
        fun input(id: String, x: Float) = FlowPort(id, id, Offset(x, 0f), card, output = false)
        val ports = listOf(input("blocked", 12f), input("first", 6f), input("second", 18f))
        val connection = FlowCanvasConnection()
        connection.drag("source", Offset(500f, 500f), ports, graph, 1f)
        assertNull(connection.draft?.target)
        assertEquals(0, edgeReads)
        connection.drag("source", Offset(12f, 0f), ports, graph, 1f)
        assertEquals("first", connection.draft?.target?.nodeId)
    }

    private val upper = FlowNode("upper", "Upper", x = 100f, y = 80f)
    private val lower = FlowNode("lower", "Lower", x = 100f, y = 320f)
    private val forward = FlowEdge(upper.id, lower.id, "Forward")
    private val reverse = FlowEdge(lower.id, upper.id, "Reverse")

    @Test
    fun forwardDragKeepsTheLabelAndNodesStable() {
        val offsets = listOf(0f, 1f, 2f, 1f, 0f)
        val frames = frames(offsets, edges = listOf(forward))

        assertHorizontalMotion(offsets, frames)
        assertEquals(1, frames.map { it.routes.single().label.y }.distinct().size)
        assertEquals(frames.first(), frames.last())
        assertEquals(frames.first().routes.single().label.x + 1f, frames[2].routes.single().label.x)
    }

    @Test
    fun forwardLabelStaysStableWithoutExactAlignment() {
        val offsets = listOf(23f, 24f, 25f, 24f, 23f)
        val nearbyLower = lower.copy(y = 192f)
        val frames = frames(offsets, movingNode = nearbyLower, edges = listOf(forward))
        val labels = frames.map { it.routes.single().label }
        val upperOutput = upper.y + FlowNodeH.value

        assertHorizontalMotion(offsets, frames, expectedTop = nearbyLower.y)
        assertEquals(setOf((upperOutput + nearbyLower.y) / 2f), labels.map(Offset::y).toSet())
        assertEquals(labels.first(), labels.last())
    }

    @Test
    fun backwardLineKeepsItsCorridorOnSmallHorizontalChanges() {
        val offsets = listOf(-2f, -1f, 1f, 2f, -1f)
        val frames = frames(offsets, edges = listOf(reverse))
        val corridors = frames.map { frame ->
            val route = frame.routes.single()
            val bottom = route.points[2]
            val top = route.points[3]
            assertEquals(bottom.x, top.x)
            assertEquals(top.x, route.label.x)
            assertTrue(top.x > maxOf(frame.upper.right, frame.lower.right))
            top.x
        }

        assertHorizontalMotion(offsets, frames)
        assertTrue(corridors.zipWithNext().all { (a, b) -> abs(a - b) <= 2f })
        assertEquals(corridors[1], corridors.last())
    }

    @Test
    fun nodesAloneStayStableDuringTheSameDrag() {
        val offsets = listOf(0f, 1f, 2f, 1f, 0f)
        val frames = frames(offsets, edges = emptyList())

        assertHorizontalMotion(offsets, frames)
        assertTrue(frames.all { it.routes.isEmpty() })
        assertEquals(frames.first(), frames.last())
    }

    private fun frames(
        offsets: List<Float>,
        movingNode: FlowNode = lower,
        edges: List<FlowEdge>,
    ): List<Frame> = offsets.map { offset ->
        val ports = buildFlowPorts(
            nodes = listOf(upper, movingNode),
            nodePosition = { node ->
                val dragX = if (node.id == movingNode.id) offset else 0f
                Offset(node.x + dragX, node.y)
            },
            start = Offset.Zero,
            startLabel = "Start",
            end = Offset(0f, 500f),
            endLabel = "End",
        )
        Frame(
            upper = ports.first { it.nodeId == upper.id }.card,
            lower = ports.first { it.nodeId == movingNode.id }.card,
            routes = layoutFlowEdges(edges, ports).map(FlowEdgeLayout::route),
        )
    }

    private fun assertHorizontalMotion(offsets: List<Float>, frames: List<Frame>, expectedTop: Float = lower.y) {
        assertEquals(setOf(upper.x), frames.map { it.upper.left }.toSet())
        assertEquals(setOf(upper.y), frames.map { it.upper.top }.toSet())
        assertEquals(offsets.map { lower.x + it }, frames.map { it.lower.left })
        assertEquals(setOf(expectedTop), frames.map { it.lower.top }.toSet())
    }

    private data class Frame(val upper: Rect, val lower: Rect, val routes: List<FlowEdgeRoute>)
}
