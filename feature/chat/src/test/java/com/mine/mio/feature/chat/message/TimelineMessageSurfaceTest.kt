package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.*
import com.mine.mio.feature.chat.message.parts.LocalProcessStepExpansion
import com.mine.mio.feature.chat.message.presentation.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimelineMessageSurfaceTest {
    @get:Rule val compose = createComposeRule()
    private val geometry = TimelineSurfaceGeometry()
    private val list = LazyListState()
    private val hosts = HostFacts(geometry)
    private var rows by mutableStateOf(emptyList<ChatRow>())
    private var message by mutableStateOf(ChatMessage("message", ChatRole.User, emptyList()))
    private var fontScale by mutableStateOf(1f)
    private var width by mutableStateOf(360.dp)
    private var height = 580.dp
    private var revision = 0L
    private lateinit var scope: CoroutineScope

    @Test fun assistantProcessToolsAndBodyKeepOneActualOuterHostWithChromeOutside() {
        set(ChatRole.Assistant, listOf(ChatMessagePart.Thinking("visible thinking"),
            ChatMessagePart.Tool("surface_tool", "{\"result\":\"real result\"}", toolCallId = "call"),
            ChatMessagePart.Text("First body.\n\nSecond body.")))
        mount()
        await { hosts.placed().size == 1 && geometry.current().keys.containsAll(rows.map { it.key }) }
        compose.runOnIdle {
            val segment = hosts.placed().single().first
            assertEquals("message", segment.key.surfaceOwnerId)
            assertEquals(SurfaceRole.ASSISTANT_BODY, segment.key.surfaceRole)
            assertTrue(rows.count { it.decoration.surfaceRole == SurfaceRole.ASSISTANT_BODY } >= 5)
            val header = rows.single { (it.payload as? RowPayload.ChromePayload)?.tag == "header" }
            val footer = rows.single { (it.payload as? RowPayload.ChromePayload)?.tag == "footer" }
            assertTrue(geometry.current().getValue(header.key).bottom <= segment.topPx)
            assertTrue(segment.topPx + segment.heightPx <= geometry.current().getValue(footer.key).top)
            assertEquals(1, segments().size)
            assertEquals(1, hosts.active.size)
        }
    }

    @Test fun userParagraphsShareNaturalWidthAndSourceOrFontChangesCanShrinkIt() {
        set(ChatRole.User, listOf(ChatMessagePart.Text("Short.\n\nA little wider.\n\nEnd.")))
        mount()
        await { hosts.placed().size == 1 && bodyBounds().size == 3 && bodyBounds().map { it.width }.distinct().size == 1 }
        val before = compose.runOnIdle {
            val segment = segments().single()
            assertTrue("A short user message must not become full width", segment.widthPx < geometry.root!!.size.width * .8f)
            assertEquals(1, hosts.active.size)
            val first = compose.onNodeWithText("Short.").fetchSemanticsNode().positionInRoot.x
            val second = compose.onNodeWithText("A little wider.").fetchSemanticsNode().positionInRoot.x
            assertEquals("All text starts share the original bubble's inner left edge", first, second, 1f)
            segment.widthPx
        }
        compose.runOnIdle { fontScale = .75f }
        await { segments().singleOrNull()?.widthPx?.let { it < before } == true && bodyBounds().map { it.width }.distinct().size == 1 }
        val smallerFont = compose.runOnIdle { segments().single().widthPx }
        compose.runOnIdle { set(ChatRole.User, listOf(ChatMessagePart.Text("Tiny"))) }
        await { bodyBounds().size == 1 && segments().singleOrNull()?.widthPx?.let { it < smallerFont } == true }
        compose.runOnIdle { assertEquals(1, hosts.active.size) }
    }

    @Test fun measuredNaturalMessageWidthSurvivesTheWidestRowLeavingLazyComposition() {
        height = 230.dp
        set(ChatRole.User, listOf(ChatMessagePart.Text((listOf("The widest measured user paragraph.") +
            (1..32).map { "Small $it." }).joinToString("\n\n"))))
        val widest = rows.first { it.payload is RowPayload.DocumentBlockPayload }.key
        mount()
        await { segments().size == 1 && hosts.placed().size == 1 }
        val before = compose.runOnIdle { segments().single().widthPx }
        compose.runOnIdle { scope.launch { list.scrollToItem(18) } }
        await { list.firstVisibleItemIndex >= 18 && !list.isScrollInProgress && widest !in geometry.current() && hosts.placed().size == 1 }
        compose.runOnIdle {
            assertFalse(list.layoutInfo.visibleItemsInfo.any { it.key == widest.toString() })
            assertEquals(before, segments().single().widthPx)
            assertEquals(1, hosts.active.size)
            assertTrue("Rows remain genuinely virtualized", geometry.current().size < rows.size)
        }
        compose.runOnIdle { width = 220.dp }
        await { geometry.root!!.size.width < before && segments().singleOrNull()?.widthPx?.let { it <= geometry.root!!.size.width } == true }
        compose.runOnIdle { assertEquals(1, hosts.active.size) }
    }

    @Test fun verticalScrollDoesNotRemeasureTheSharedWidthOrItsText() {
        rows = (0..5).map { index -> ChatRow(RowKey("message", PartKey.Body(0), "row-$index"),
            RowContentType.PARAGRAPH, 1, SourceSpan.EMPTY,
            GroupDecoration("message", SurfaceRole.USER_BUBBLE, 0, index == 0, index == 5),
            RowPayload.PlainTextPayload(if (index == 0) "A naturally wider text." else "Short $index")) }
        val measured = mutableMapOf<RowKey, Int>()
        compose.setContent {
            scope = rememberCoroutineScope()
            MioTheme { Box(Modifier.width(360.dp).height(200.dp)) {
                TimelineSurfaceLayer(rows, list, geometry, config(), Modifier.fillMaxSize(),
                    observeHost = { HostElement(hosts, it) }) {
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                        items(rows, key = { it.key.toString() }) { row ->
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
                                BasicText((row.payload as RowPayload.PlainTextPayload).text,
                                    Modifier.timelineSurfaceRow(row, geometry).messageSurfaceWidth(row)
                                        .padding(12.dp).height(65.dp).layout { child, constraints ->
                                            measured[row.key] = measured.getOrDefault(row.key, 0) + 1
                                            val placeable = child.measure(constraints)
                                            layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                                        })
                            }
                        }
                    }
                }
            } }
        }
        await { hosts.placed().size == 1 }
        repeat(3) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        val visible = compose.runOnIdle { list.layoutInfo.visibleItemsInfo.map { it.key.toString() }.toSet() }
        val before = compose.runOnIdle { rows.filter { it.key.toString() in visible }.associate { it.key to measured.getValue(it.key) } }
        compose.runOnIdle { scope.launch { list.scrollBy(6f) } }
        await { list.firstVisibleItemScrollOffset > 0 && !list.isScrollInProgress }
        repeat(3) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        compose.runOnIdle {
            assertEquals(visible, list.layoutInfo.visibleItemsInfo.map { it.key.toString() }.toSet())
            assertEquals("Only actual Y changed; natural/shared width and child Text must not measure again", before,
                before.keys.associateWith { measured.getValue(it) })
        }
    }

    private fun set(role: ChatRole, parts: List<ChatMessagePart>) {
        message = ChatMessage("message", role, parts)
        val stamp = SourceStamp(1, ++revision, CompletionMode.TERMINAL)
        val documents = PartKeyMapper.map(parts).mapNotNull { (key, part) ->
            val source = (part as? ChatMessagePart.Text)?.content ?: return@mapNotNull null
            val id = DocumentId("surfaces", message.id, key)
            id to ChatDocumentCompiler.compileCold(id, stamp, DisplayOptions(latexEnabled = false), source)
        }.toMap()
        val original = ChatPresentationProjector().projectRows(listOf(message), documents, "surfaces")
        val structure = structureTimelineRows(original, listOf(message))
        val processes = TimelineProcessState().also { it.expanded = structure.processSteps.keys.toList() }
        rows = timelineVisibleRows(TimelinePresentation(messages = listOf(message), documents = documents,
            rows = structure.rows, structure = structure), processes, withMotion = false,
            config = config(), readOnly = false)
    }

    private fun mount() {
        compose.setContent {
            val density = LocalDensity.current
            scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MioTheme {
                    Box(Modifier.width(width).height(height)) {
                        TimelineSurfaceLayer(rows, list, geometry, config(), Modifier.fillMaxSize(),
                            observeHost = { HostElement(hosts, it) }) {
                            LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                                items(rows, key = { it.key.toString() }) { row ->
                                    val open = remember(row.key) { mutableStateOf(true) }
                                    CompositionLocalProvider(LocalProcessStepExpansion provides open) {
                                        Box(Modifier.fillMaxWidth(), contentAlignment = if (message.role == ChatRole.User) Alignment.TopEnd else Alignment.TopStart) {
                                            FlatMessageRow(row, message, message.parts, config(), false, null,
                                                FlatMessageActions({}, { _, _ -> }, {}, { _, _ -> }), Modifier.timelineSurfaceRow(row, geometry),
                                                processSteps = message.parts.filter { it is ChatMessagePart.Thinking || it is ChatMessagePart.Tool },
                                                processExpanded = true)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun config() = MessageDisplayConfig(latexEnabled = false, tokenStats = false, dateTime = false, avatarSurge = false)
    private fun bodyBounds() = geometry.current().filterKeys { key -> rows.any { it.key == key && it.payload is RowPayload.DocumentBlockPayload } }.values.toList()
    private fun segments(): List<VisibleSurfaceSegment> = geometry.root?.let { root -> geometry.visibleSegments(rows,
        list.layoutInfo.visibleItemsInfo, Rect(0f, 0f, root.size.width.toFloat(), root.size.height.toFloat())) }.orEmpty()
    private fun await(predicate: () -> Boolean) = compose.waitUntil(15_000) {
        Snapshot.sendApplyNotifications(); compose.mainClock.advanceTimeByFrame(); compose.waitForIdle(); predicate()
    }

    private class HostFacts(val geometry: TimelineSurfaceGeometry) {
        val active = linkedMapOf<Any, Pair<VisibleSurfaceSegment, Rect?>>()
        fun placed() = active.values.filter { it.second != null }
    }
    private data class HostElement(val facts: HostFacts, val segment: VisibleSurfaceSegment) : ModifierNodeElement<HostNode>() {
        override fun create() = HostNode(facts, segment)
        override fun update(node: HostNode) { node.segment = segment }
    }
    private class HostNode(private val facts: HostFacts, var segment: VisibleSurfaceSegment) : Modifier.Node(), LayoutAwareModifierNode {
        private val identity = Any()
        override fun onAttach() { facts.active[identity] = segment to null }
        override fun onDetach() { facts.active.remove(identity) }
        override fun onPlaced(coordinates: LayoutCoordinates) {
            val origin = facts.geometry.root?.localPositionOf(coordinates, Offset.Zero) ?: return
            facts.active[identity] = segment to Rect(origin.x, origin.y, origin.x + coordinates.size.width, origin.y + coordinates.size.height)
        }
    }
}
