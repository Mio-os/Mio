package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.ContentViewport
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.render.LocalContentViewport
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource
import com.mine.mio.feature.chat.message.parts.LocalOpenProcessSheet
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class DragFlingHandoffTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun dragToFlingHandoffDoesNotEmitSpuriousSettledTrueBeforePreFling() = runBlocking {
        val list = LazyListState()
        val follow = FollowState(24f, 12f)
        val touch = ListTouchFlag()
        val controller = MessageScrollController(list, follow, touch)

        assertTrue("Initially idle list must be settled", controller.isSettled)

        // 1. Pointer DOWN + drag
        touch.gestureSerial++
        touch.touching = true
        touch.dragged = true
        assertFalse(controller.isSettled)

        // 2. Pointer UP on Initial pass: beginFlingHandoff BEFORE releasing touching
        touch.beginFlingHandoff(touch.gestureSerial)
        touch.touching = false
        touch.dragged = false
        assertFalse(
            "Gap between Initial UP and Main onPreFling must NEVER flip settled=true",
            controller.isSettled,
        )
        assertTrue(controller.userScrolling)

        // 3. onPreFling takes over with activeFlingCount and clears pendingFlingHandoff
        val flingEntered = CompletableDeferred<Unit>()
        val releaseFling = CompletableDeferred<Unit>()
        val flingJob = launch {
            controller.userScrollConnection.onPreFling(Velocity(0f, -2400f))
            flingEntered.complete(Unit)
            releaseFling.await()
            controller.userScrollConnection.onPostFling(Velocity(0f, -2400f), Velocity.Zero)
        }
        flingEntered.await()
        assertFalse("Pending handoff must be cleared once onPreFling owns active fling", touch.pendingFlingHandoff)
        assertTrue("Active fling must keep userScrolling=true", controller.userFlinging)
        assertFalse("Active fling must stay unsettled", controller.isSettled)

        // 4. Fling finishes -> settles cleanly
        releaseFling.complete(Unit)
        flingJob.join()
        assertFalse(controller.userFlinging)
        assertTrue("Must settle cleanly once fling finishes", controller.isSettled)
    }

    @Test
    fun stationaryTapSettlesImmediatelyWhileRealSwipeFlingHasNoMidGestureSettledGlitch() {
        lateinit var touch: ListTouchFlag
        lateinit var controller: MessageScrollController
        val settledTransitions = mutableListOf<Boolean>()

        compose.setContent {
            MioTheme {
                val list = rememberLazyListState()
                val follow = remember { FollowState(24f, 12f) }
                val flag = remember { ListTouchFlag() }
                val ctrl = remember(list, follow, flag) { MessageScrollController(list, follow, flag) }
                SideEffect {
                    touch = flag
                    controller = ctrl
                }
                LaunchedEffect(ctrl) {
                    snapshotFlow { ctrl.isSettled }.collect { settledTransitions += it }
                }
                Box(Modifier.width(393.dp).height(800.dp)) {
                    LazyColumn(
                        state = list,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("handoff-list")
                            .trackListTouch(flag)
                            .nestedScroll(ctrl.userScrollConnection),
                    ) {
                        items(60) { Box(Modifier.fillMaxWidth().height(120.dp)) }
                    }
                }
            }
        }
        compose.waitForIdle()

        // Negative case 1: True stationary tap (down -> up without drag) must NEVER arm fling handoff and settles cleanly.
        settledTransitions.clear()
        compose.onNodeWithTag("handoff-list").performTouchInput {
            down(Offset(100f, 400f))
            advanceEventTime(50)
            up()
        }
        compose.waitForIdle()
        assertFalse("Stationary tap must not arm pendingFlingHandoff", touch.pendingFlingHandoff)
        assertTrue("Stationary tap must settle immediately", controller.isSettled)

        // Positive case: Real drag -> fling swipe must transition unsettled -> settled ONCE (no spurious mid-handoff settled=true).
        settledTransitions.clear()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("handoff-list").performTouchInput {
                swipeUp(startY = 650f, endY = 150f, durationMillis = 120)
            }
            repeat(60) {
                compose.runOnUiThread { Snapshot.sendApplyNotifications() }
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        assertTrue("Swipe fling must finish settled", controller.isSettled)
        assertEquals(
            "Drag->fling must emit at most one false->true settle transition (no frame-0 handoff glitch): $settledTransitions",
            listOf(false, true),
            settledTransitions,
        )
    }

    @Test
    fun nonFlingDragGraceExpiresCleanlySoListNeverSticksUnsettled() {
        lateinit var touch: ListTouchFlag
        lateinit var controller: MessageScrollController

        compose.setContent {
            MioTheme {
                val list = rememberLazyListState()
                val follow = remember { FollowState(24f, 12f) }
                val flag = remember { ListTouchFlag() }
                val ctrl = remember(list, follow, flag) { MessageScrollController(list, follow, flag) }
                SideEffect {
                    touch = flag
                    controller = ctrl
                }
                // Deliberately omit nestedScroll(ctrl.userScrollConnection) to simulate a child-consumed horizontal drag
                // where the vertical LazyColumn never invokes onPreFling.
                Box(Modifier.width(393.dp).height(800.dp).testTag("no-fling-box").trackListTouch(flag))
            }
        }
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("no-fling-box").performTouchInput {
                down(Offset(50f, 200f))
                moveTo(Offset(250f, 200f), delayMillis = 32)
                up()
            }
            compose.runOnUiThread { Snapshot.sendApplyNotifications() }
            assertTrue("Dragged UP must briefly arm handoff guard", touch.pendingFlingHandoff)
            assertFalse(controller.isSettled)

            repeat(FlingHandoffGraceFrames + 2) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
            assertFalse("Grace window must expire cleanly when no fling starts", touch.pendingFlingHandoff)
            assertTrue("Controller must return to settled after grace window", controller.isSettled)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun messageRowContentTypeDistinguishesTriggerUserShortProseCodeMediaAndHeaderBuckets() {
        val user = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("Hi")))
        val trigger = ChatMessage("t1", ChatRole.User, listOf(ChatMessagePart.Text("cron")), source = MessageSource.SCHEDULE)
        val shortReply = ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("Done.")))
        val longReply = ChatMessage("a2", ChatRole.Assistant, listOf(ChatMessagePart.Text("x".repeat(AssistantRichTextCharsThreshold))))
        val foldReply = ChatMessage(
            "a3",
            ChatRole.Assistant,
            listOf(
                ChatMessagePart.Thinking("step 1"),
                ChatMessagePart.Text("Short final answer"),
            ),
        )
        val toolReply = ChatMessage(
            "a4",
            ChatRole.Assistant,
            listOf(ChatMessagePart.Tool("search", "ok"), ChatMessagePart.Text("ok")),
        )
        val codeReply = ChatMessage(
            "a5",
            ChatRole.Assistant,
            listOf(ChatMessagePart.Text("Here is code:\n```kotlin\nval x = 1\n```")),
        )
        val mediaReply = ChatMessage(
            "a6",
            ChatRole.Assistant,
            listOf(ChatMessagePart.Image("https://example.com/a.png")),
        )
        val summaryReply = ChatMessage(
            "a7",
            ChatRole.Assistant,
            listOf(ChatMessagePart.Summary("Conversation summary", foldedFromId = "m1", foldedToId = "m2")),
        )
        val headerOnlyTurn = TurnRowPresentation(hasVisibleBody = false, renderRow = true)

        assertEquals("user_message", messageRowContentType(user))
        assertEquals("trigger", messageRowContentType(trigger))
        assertEquals("assistant_short", messageRowContentType(shortReply))
        assertEquals("assistant_streaming", messageRowContentType(shortReply, streaming = true))
        assertEquals("assistant_long_prose", messageRowContentType(longReply))
        // Thinking/Tool 已折入顶栏 TurnProcessPill，不再污染重型正文/代码块预取耗时均值
        assertEquals("assistant_short", messageRowContentType(foldReply))
        assertEquals("assistant_short", messageRowContentType(toolReply))
        assertEquals("assistant_code_or_table", messageRowContentType(codeReply))
        assertEquals("assistant_media_card", messageRowContentType(mediaReply))
        assertEquals("assistant_summary", messageRowContentType(summaryReply))
        assertEquals("assistant_header_only", messageRowContentType(toolReply, turn = headerOnlyTurn))
        assertEquals(listOf(5, 6, 7, 8, 1, 0), collectUpcomingMessageIndices(10, firstVisible = 2, lastVisible = 4, scrollDirection = 1).toList())
        assertEquals(listOf(2, 1, 0, 5, 6), collectUpcomingMessageIndices(10, firstVisible = 3, lastVisible = 4, scrollDirection = -1).toList())
    }

    @Test
    fun markdownTextWithDividerQuoteAndListPreservesWidthAndHeightOnSettle() {
        val sample = """
            Hi

            ---

            > Short quote

            - One
            - Two
        """.trimIndent()
        var streaming by mutableStateOf(true)
        var measuredSize by mutableStateOf(IntSize.Zero)
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 1080f, 2000f)) }

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalBodyStreaming provides streaming,
                    LocalContentViewport provides viewport,
                ) {
                    Box(Modifier.widthIn(max = 320.dp).onSizeChanged { measuredSize = it }) {
                        MarkdownText(content = sample, latexEnabled = false)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Short quote", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        val streamingSize = measuredSize
        assertTrue("Streaming size must be measured: $streamingSize", streamingSize.width > 0 && streamingSize.height > 0)

        compose.runOnIdle { streaming = false }
        compose.waitForIdle()
        val settledSize = measuredSize
        assertEquals(
            "Settled prose run with Divider/Quote/List must keep identical width (no narrow snap)",
            streamingSize.width,
            settledSize.width,
        )
        assertEquals(
            "Settled prose run with Divider/Quote/List must keep identical height",
            streamingSize.height,
            settledSize.height,
        )
    }

    @Test
    fun inlineSelectionEnterAndExitPreservesProcessTriggerIdentityAndExcludesNonBodyText() {
        val state = MessageInteractionState()
        val list = LazyListState()
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 1080f, 2000f)) }
        val openedSheetIds = mutableListOf<String>()
        val siblingAbove = ChatMessage(
            id = "sibling-fold-msg",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Thinking("Sibling expanded thought", createdAt = 1_000L, finishedAt = 5_000L),
                ChatMessagePart.Text("Sibling text must stay non-selectable."),
            ),
        )
        val message = ChatMessage(
            id = "fold-select-msg",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Thinking("Expanded thought detail marker", createdAt = 1_000L, finishedAt = 3_000L),
                ChatMessagePart.Text("Selectable paragraph alpha.\n\nSelectable paragraph beta."),
            ),
        )
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalMessageInteraction provides state,
                    LocalContentViewport provides viewport,
                    LocalOpenProcessSheet provides { openedSheetIds += it },
                ) {
                    NativeMessageSelection(state) {
                        LazyColumn(Modifier.width(360.dp).height(720.dp), state = list) {
                            item(key = siblingAbove.id) {
                                MessageBubble(
                                    message = siblingAbove,
                                    versions = null,
                                    onRegenerate = {},
                                    onSwipeVersion = { _, _ -> },
                                    onDelete = {},
                                    onEdit = { _, _ -> },
                                    config = MessageDisplayConfig(latexEnabled = false, tokenStats = false),
                                )
                            }
                            item(key = message.id) {
                                MessageBubble(
                                    message = message,
                                    versions = null,
                                    onRegenerate = {},
                                    onSwipeVersion = { _, _ -> },
                                    onDelete = {},
                                    onEdit = { _, _ -> },
                                    config = MessageDisplayConfig(latexEnabled = false, tokenStats = false),
                                )
                            }
                        }
                    }
                    InlineSelectionLifecycle(state, list)
                }
            }
        }
        compose.waitForIdle()

        // Clean Muse/Gemini bubbles expose single-line ProcessTriggerRows that open the sheet (zero inline expansion).
        compose.onNodeWithText("思考 4.0s").assertIsDisplayed().performClick()
        compose.onNodeWithText("思考 2.0s").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf(siblingAbove.id, message.id), openedSheetIds)
        assertTrue(
            "Thinking detail rows must not expand inline inside chat bubbles",
            compose.onAllNodesWithText("思考了", substring = true).fetchSemanticsNodes().isEmpty(),
        )
        val siblingHeaderBeforeId = compose.onNodeWithText("思考 4.0s").fetchSemanticsNode().id
        val targetHeaderBeforeId = compose.onNodeWithText("思考 2.0s").fetchSemanticsNode().id

        // Enter inline selection on target bubble: BOTH trigger rows keep identical node identity,
        // and neither sibling text nor ProcessTriggerRow labels leak into SelectionContainer.
        compose.runOnIdle {
            state.open(message.id, IntOffset.Zero, Offset.Unspecified)
            state.select(
                state.active as MessageInteraction.Menu,
                message,
                MessageSelectionBody(messageBodyTextParts(message.parts), markdownEnabled = true, latexEnabled = false),
            )
        }
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
        assertTrue("Inline selection must activate", state.active is MessageInteraction.Selecting)
        assertTrue("Selection must select text", state.selection.selectedTexts.isNotEmpty())
        val registeredTexts = compose.runOnIdle { state.selection.getSelectableTexts().joinToString("\n") { it.text } }
        assertTrue("Target body text must be selectable: $registeredTexts", "Selectable paragraph alpha." in registeredTexts)
        assertFalse("Sibling body text must stay excluded: $registeredTexts", "Sibling text must stay non-selectable." in registeredTexts)
        assertFalse("ProcessTriggerRow label must stay excluded: $registeredTexts", "思考 2.0s" in registeredTexts)
        assertEquals(
            "Target trigger row node identity must survive null -> Selecting transition",
            targetHeaderBeforeId,
            compose.onNodeWithText("思考 2.0s").fetchSemanticsNode().id,
        )
        assertEquals(
            "Sibling trigger row node identity above target must survive null -> Selecting transition",
            siblingHeaderBeforeId,
            compose.onNodeWithText("思考 4.0s").fetchSemanticsNode().id,
        )

        // Exit inline selection: both trigger rows keep identical node identity.
        compose.runOnIdle { state.active?.let(state::close) }
        compose.waitForIdle()
        assertEquals(
            "Target trigger row node identity must survive Selecting -> null transition",
            targetHeaderBeforeId,
            compose.onNodeWithText("思考 2.0s").fetchSemanticsNode().id,
        )
        assertEquals(
            "Sibling trigger row node identity must survive Selecting -> null transition",
            siblingHeaderBeforeId,
            compose.onNodeWithText("思考 4.0s").fetchSemanticsNode().id,
        )
    }

    @Test
    fun markdownTextTransitionsFromStreamingToBatchedProseChunksOnSettle() {
        val text = (1..12).joinToString("\n\n") { "Settled line marker #$it" }
        var streaming by mutableStateOf(true)
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 1080f, 2000f)) }

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalBodyStreaming provides streaming,
                    LocalContentViewport provides viewport,
                ) {
                    Box(Modifier.width(360.dp)) {
                        MarkdownText(content = text, latexEnabled = false)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Settled line marker #12", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        // While streaming, blocks render individually (12 nodes).
        val streamingNodes = compose.onAllNodesWithText("Settled line marker #", substring = true)
            .fetchSemanticsNodes().size
        assertEquals(12, streamingNodes)

        // Once settled (!streaming), MarkdownText must compact into 5-paragraph settled prose chunks (5, 5, 2 -> 3 nodes).
        compose.runOnIdle { streaming = false }
        compose.waitForIdle()
        val settledNodes = compose.onAllNodesWithText("Settled line marker #", substring = true)
            .fetchSemanticsNodes().size
        assertEquals(3, settledNodes)
    }
}
