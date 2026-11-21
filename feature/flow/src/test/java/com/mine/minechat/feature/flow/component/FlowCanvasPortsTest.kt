package com.mine.minechat.feature.flow.component

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlowCanvasPortsTest {
    @get:Rule val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val canvas get() = compose.onNodeWithTag("flow-canvas")
    private val commits = mutableListOf<Pair<String, String>>()
    private val nodeMoves = mutableListOf<String>()
    private var addedNodes = 0

    @Test fun twoTapsConnectOutsideTheTenDpDots() {
        showCanvas()
        assertEquals(10f, port(Upper, output = true).fetchSemanticsNode().boundsInRoot.width, 0.1f)
        tap(center(Upper, output = true) + Offset(20f, 0f))
        port(Upper, output = true).assertIsSelected()
        port(Upper, output = false).assertHasNoClickAction()
        port(Lower, output = false).assertHasClickAction()
        tap(center(Lower, output = false) + Offset(-20f, -3f))

        assertCommits("upper" to "lower")
        port(Upper, output = true).assertIsNotSelected()
        assertEquals(0, addedNodes)
    }

    @Test fun dragHighlightsTheSnappedPortAndCommitsOnlyOnRelease() {
        showCanvas()
        val source = center(Upper, output = true) + Offset(18f, 0f)
        val target = center(Lower, output = false)
        canvas.performTouchInput {
            down(source)
            moveTo(target + Offset(15f, -13f))
        }
        port(Lower, output = false).assertIsSelected()
        assertCommits()

        canvas.performTouchInput { moveTo(target + Offset(92f, -40f)) }
        port(Lower, output = false).assertIsNotSelected()
        canvas.performTouchInput {
            moveTo(target + Offset(-19f, -4f))
            up()
        }
        assertCommits("upper" to "lower")
        assertTrue(nodeMoves.isEmpty())
    }

    @Test fun releaseOnBlankSpaceCancelsWithoutAddingOrConnecting() {
        showCanvas()
        val source = center(Upper, output = true)
        canvas.performTouchInput {
            down(source)
            moveTo(source + Offset(104f, 55f))
            up()
        }
        assertCommits()
        port(Upper, output = true).assertIsNotSelected()
        assertEquals(0, addedNodes)

        tap(source)
        tap(source + Offset(104f, 55f))
        port(Upper, output = true).assertIsNotSelected()
        assertEquals(0, addedNodes)
    }

    @Test fun sourceAndFinalPortsKeepTheirDirectionRules() {
        showCanvas()
        val start = context.getString(R.string.flow_start_label)
        val end = context.getString(R.string.flow_end_label)
        tap(center(start, output = true))
        port(end, output = false).assertHasNoClickAction()
        tap(center(Upper, output = false))
        tap(center(Lower, output = true))
        tap(center(end, output = false))
        assertCommits(FLOW_START to "upper", "lower" to FLOW_END)
    }

    @Test fun existingEdgeIsExcludedFromTheAvailableTargets() {
        showCanvas(edges = listOf(FlowEdge("upper", "lower", route = "preserved")))
        tap(center(Upper, output = true))
        port(Lower, output = false).assertHasNoClickAction()
        tap(center(Lower, output = false))
        assertCommits()
    }

    @Test fun shrinkingTheCanvasKeepsTheScreenSpaceTouchRadius() {
        showCanvas()
        canvas.performTouchInput {
            pinch(
                start0 = Offset(35f, 228f), start1 = Offset(352f, 228f),
                end0 = Offset(102f, 228f), end1 = Offset(285f, 228f),
            )
        }
        assertTrue(port(Upper, output = true).fetchSemanticsNode().boundsInRoot.width < 9f)
        tap(center(Upper, output = true) + Offset(20f, 0f))
        port(Upper, output = true).assertIsSelected()
        tap(center(Lower, output = false) + Offset(-20f, 0f))
        assertCommits("upper" to "lower")
    }

    private fun showCanvas(edges: List<FlowEdge> = emptyList()) {
        val graph = FlowGraph(
            nodes = listOf(
                FlowNode("upper", Upper, 100f, 80f),
                FlowNode("lower", Lower, 108f, 320f),
            ),
            edges = edges,
            startX = 18f, startY = 12f,
            endX = 34f, endY = 510f,
        )
        compose.setContent {
            MineChatTheme {
                FlowCanvas(
                    graph = graph,
                    onNodeTap = {}, onNodeLongPress = {}, onEdgeTap = {},
                    onAddNodeAt = { _, _ -> addedNodes++ },
                    onMoveNode = { id, _, _ -> nodeMoves += id },
                    onMoveStart = { _, _ -> }, onMoveEnd = { _, _ -> },
                    onConnect = { from, to -> commits += from to to },
                    modifier = Modifier.testTag("flow-canvas"),
                )
            }
        }
    }

    private fun port(label: String, output: Boolean) = compose.onNodeWithContentDescription(
        context.getString(if (output) R.string.flow_output_port else R.string.flow_input_port, label),
    )

    private fun center(label: String, output: Boolean): Offset =
        port(label, output).fetchSemanticsNode().boundsInRoot.center -
            canvas.fetchSemanticsNode().boundsInRoot.topLeft

    private fun tap(position: Offset) = canvas.performTouchInput { click(position) }

    private fun assertCommits(vararg expected: Pair<String, String>) {
        assertEquals(expected.toList(), compose.runOnIdle { commits.toList() })
    }

    private companion object {
        const val Upper = "Upper node"
        const val Lower = "Lower node"
    }
}
