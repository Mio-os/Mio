package com.mine.mio.feature.chat.message

import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.parts.richtext.LocalChatProjector
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import com.mine.mio.feature.chat.message.presentation.ChatRow
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import com.mine.mio.feature.chat.message.presentation.RowContentType
import com.mine.mio.feature.chat.message.presentation.RowKey
import com.mine.mio.feature.chat.message.presentation.RowPayload
import com.mine.mio.feature.chat.message.presentation.SurfaceRole
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Cold raw input enters the real page before any parsing. Observations are actual layout /
 * pre-draw facts, never a warmed document mounted after preparation. No UI input is injected. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w480dp-h1000dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageTimelineColdFirstFrameTest {
    @get:Rule val compose = createComposeRule()

    @Test fun coldMixedMessagePublishesItsFirstReadableContentWithoutEmptyReadySlotsOrSplitOuterSurfaces() {
        val dispatcher = QueuedCompiler()
        val projector = ChatPresentationProjector(dispatcher)
        val thought = "COLD_THOUGHT already recorded."
        val body = "COLD_BODY_FIRST already recorded.\n\nCOLD_BODY_SECOND already recorded."
        val result = "{\"cold_result\":\"COLD_TOOL_RESULT\"}"
        val message = ChatMessage("cold-reply", ChatRole.Assistant, listOf(
            ChatMessagePart.Thinking(thought, createdAt = 1, finishedAt = 2),
            ChatMessagePart.Tool("cold_tool", result, arguments = "{}", toolCallId = "cold-call"),
            ChatMessagePart.Text(body),
        ))
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).also { it.currentState = Lifecycle.State.RESUMED }
        }
        var page: MessageTimelineState? = null
        var processState: TimelineProcessState? = null
        val commits = mutableListOf<Commit>()
        val draws = mutableListOf<BodyPlacement>()
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                CompositionLocalProvider(LocalChatProjector provides projector, LocalLifecycleOwner provides lifecycle) {
                    val view = LocalView.current
                    DisposableEffect(view) {
                        val observer = view.viewTreeObserver
                        val listener = ViewTreeObserver.OnPreDrawListener {
                            page?.let(::actualBodyPlacement)?.let(draws::add)
                            true
                        }
                        observer.addOnPreDrawListener(listener)
                        onDispose { if (observer.isAlive) observer.removeOnPreDrawListener(listener) }
                    }
                    MioTheme {
                        Box(Modifier.width(460.dp).height(900.dp)) {
                            MessageTimelinePage(messages = listOf(message), generating = false,
                                awaitingFirstToken = false, awaitingRound = false, flowNode = null, retrying = null,
                                hasOlder = false, newerCount = 0, loadingOlder = false, onLoadPage = {}, onWarmPages = {},
                                onJumpToLatest = {}, versions = emptyMap(), skin = null, macroEvaluator = null,
                                actions = FlatMessageActions({}, { _, _ -> }, {}, { _, _ -> }), modifier = Modifier,
                                innerPadding = PaddingValues(), config = MessageDisplayConfig(latexEnabled = false,
                                    avatarSurge = false, dateTime = false, tokenStats = false),
                                sessionId = "cold-first", savedScroll = null, contentTopInset = 0.dp,
                                readOnly = true, sentMessageId = null, onState = { state, processes ->
                                    page = state
                                    processState = processes
                                    commits += Commit(document(state.rows, PartKey.Body(0))?.s1Source,
                                        state.rows.any { it.key.partKey == PartKey.Body(0) &&
                                            (it.payload as? RowPayload.PlainTextPayload)?.text == "" },
                                        state.rows.any { (it.payload as? RowPayload.ChromePayload)?.tag?.startsWith("process:") == true })
                                })
                        }
                    }
                }
            }
            await { dispatcher.pending > 0 }
            assertNull("A cold unresolved page has not published message content", page)
            assertTrue("Loading must really occupy positive layout, not disappear", hasPlacedLoader())
            assertTrue("The fresh projector must really miss both semantic sources",
                projector.getCached(body, com.mine.mio.feature.chat.message.document.DisplayOptions(true, false, false)) == null)

            assertTrue(dispatcher.runNext()) // Thinking completes; body compilation remains deliberately blocked.
            await { dispatcher.pending > 0 }
            repeat(3) { frame() }
            assertEquals("The completed compiler task really delivered the thought semantic product", thought,
                projector.getCached(thought, com.mine.mio.feature.chat.message.document.DisplayOptions(false, false, false))?.s1Source)
            assertNull("The body product is genuinely still cold and blocked",
                projector.getCached(body, com.mine.mio.feature.chat.message.document.DisplayOptions(true, false, false)))
            assertNull("Thinking alone cannot publish a completed-looking empty body slot", page)
            assertTrue("An incomplete cold transaction still presents actual loading progress", hasPlacedLoader())
            assertTrue(draws.isEmpty())

            assertTrue(dispatcher.runNext())
            await { page != null && draws.isNotEmpty() }
            val firstCommit = commits.first()
            assertEquals(body, firstCommit.body)
            assertTrue("The default collapsed process header belongs to the first real face", firstCommit.processHeader)
            assertFalse("The first delivered face contains a real body, not a ready blank raw row", firstCommit.blankBody)
            val firstLayout = draws.first()
            assertEquals(body, firstLayout.source)
            assertEquals(CompletionMode.TERMINAL, firstLayout.mode)
            assertTrue("The first readable body is real nonzero current-source text layout", firstLayout.height > 0)
            assertTrue(firstLayout.lineY >= 0)
            // Production grouping over the actual page's placed geometry; this does not
            // assert that the separate material sibling has already drawn in this frame.
            assertEquals("First readable frame geometry resolves to one outer message segment", 1, firstLayout.surfaces)

            compose.runOnIdle {
                val processes = checkNotNull(processState)
                processes.expanded = checkNotNull(page).rows.mapNotNull { row ->
                    (row.payload as? RowPayload.ChromePayload)?.tag
                        ?.takeIf { it.startsWith("process:") }?.removePrefix("process:")
                }
                processes.step(RowKey(message.id, PartKey.Thinking(0), "think").toString()).value = true
                processes.step(RowKey(message.id, PartKey.Tool("cold-call"), "tool").toString()).value = true
            }

            await { hasPlacedText("COLD_THOUGHT") && hasPlacedText("COLD_TOOL_RESULT") &&
                hasPlacedText("COLD_BODY_FIRST") && hasPlacedText("COLD_BODY_SECOND") }
            repeat(25) { frame() }
            compose.runOnIdle {
                val current = checkNotNull(page)
                val visibleKeys = current.list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key.toString() }
                val positions = current.surfaces.current()
                val actual = current.rows.filter { it.key.toString() in visibleKeys &&
                    it.decoration.surfaceRole != SurfaceRole.NONE && (positions[it.key]?.height ?: 0f) > 0 }
                assertTrue("The opened thought must actually be on screen", actual.any { it.contentType == RowContentType.THINKING })
                assertTrue("The opened tool must actually be on screen", actual.any { it.contentType == RowContentType.TOOL_ITEM })
                val thoughtDocument = checkNotNull(document(current.rows, PartKey.Thinking(0)))
                assertEquals("Opening the process reveals the exact cold thought product", thought, thoughtDocument.s1Source)
                val thoughtRow = actual.single { it.contentType == RowContentType.THINKING }
                val thoughtAnchor = ReadAnchor(message.id, PartKey.Thinking(0), thoughtRow.key.blockSlotId,
                    SourceSpan(0, 0), textPosition = true)
                assertNotNull("The expanded thought must have real current-source text geometry",
                    current.positions.viewportOffsetFor(thoughtAnchor, thoughtRow, thoughtDocument))
                assertTrue("Both body paragraphs must really have separate positive rows", actual.count {
                    it.payload is RowPayload.DocumentBlockPayload && it.key.partKey == PartKey.Body(0) } >= 2)
                assertTrue("Visible loaded slots reach source-and-layout readiness", actual.all(current.rowReady))
                val size = checkNotNull(current.surfaces.root).size
                val segments = current.surfaces.visibleSegments(current.rows, current.list.layoutInfo.visibleItemsInfo,
                    Rect(0f, 0f, size.width.toFloat(), size.height.toFloat()))
                assertEquals("One message owns one continuous outer material, across thought/tool/body", 1, segments.size)
                val segment = segments.single()
                assertEquals(message.id, segment.key.surfaceOwnerId)
                assertFalse("The complete message top is on screen, so its outer top is closed", segment.openTop)
                assertFalse("The complete message bottom is on screen, so its outer bottom is closed", segment.openBottom)
                assertTrue("The outer surface must cover every actual content row", actual.all { row ->
                    val bounds = positions.getValue(row.key)
                    bounds.top >= segment.topPx - 1 && bounds.bottom <= segment.topPx + segment.heightPx + 1
                })
            }
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun actualBodyPlacement(state: MessageTimelineState): BodyPlacement? {
        val visible = state.list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key.toString() }
        for (row in state.rows) {
            if (row.key.partKey != PartKey.Body(0) || row.key.toString() !in visible) continue
            val document = (row.payload as? RowPayload.DocumentBlockPayload)?.document ?: continue
            val height = state.positions.rowHeight(row.key)?.takeIf { it > 0 } ?: continue
            val point = row.s1Span.start
            val anchor = ReadAnchor(row.key.messageId, row.key.partKey, row.key.blockSlotId,
                SourceSpan(point, point), textPosition = true)
            val y = state.positions.viewportOffsetFor(anchor, row, document) ?: continue
            if (y < 0 || y >= (state.positions.viewport?.size?.height ?: 0)) continue
            val size = state.surfaces.root?.takeIf { it.isAttached }?.size ?: continue
            val surfaces = state.surfaces.visibleSegments(state.rows, state.list.layoutInfo.visibleItemsInfo,
                Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())).size
            return BodyPlacement(document.s1Source, document.stamp.completionMode, height, y, surfaces)
        }
        return null
    }

    private fun document(rows: List<ChatRow>, part: PartKey): ChatDocument? = rows.asSequence()
        .filter { it.key.partKey == part }.mapNotNull { row -> when (val payload = row.payload) {
            is RowPayload.DocumentBlockPayload -> payload.document
            is RowPayload.PartPayload -> payload.document
            else -> null
        } }.firstOrNull()

    private fun hasPlacedLoader() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
        useUnmergedTree = true).fetchSemanticsNodes().any { it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 }
    private fun hasPlacedText(marker: String) = compose.onAllNodes(hasText(marker, substring = true), useUnmergedTree = true)
        .fetchSemanticsNodes().any { it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 }
    private fun await(predicate: () -> Boolean) = compose.waitUntil(15_000) { frame(); predicate() }
    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private data class Commit(val body: String?, val blankBody: Boolean, val processHeader: Boolean)
    private data class BodyPlacement(val source: String, val mode: CompletionMode, val height: Int, val lineY: Int, val surfaces: Int)
    private class QueuedCompiler : CoroutineDispatcher() {
        private val queue = ConcurrentLinkedQueue<Runnable>()
        val pending: Int get() = queue.size
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue += block }
        fun runNext(): Boolean = queue.poll()?.let { it.run(); true } ?: false
    }
}
