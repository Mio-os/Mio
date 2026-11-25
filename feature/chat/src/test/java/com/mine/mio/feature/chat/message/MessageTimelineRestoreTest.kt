package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.presentation.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Production state/effect/controller/read-position/page modifiers; no navigation or input injection.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageTimelineRestoreTest {
    @get:Rule val compose = createComposeRule()

    @Test fun temporaryTouchYieldCannotCompleteAnUnperformedSourceRestore() {
        val fixture = Fixture((1..100).joinToString(" ") { "word$it" }, sourcePoint = 200)
        assertNull("A cold history save has no Home source barrier", fixture.state.readRequest?.checkpoint)
        fixture.state.touch.touching = true
        compose.setContent { fixture.Content() }
        compose.runOnIdle {
            assertEquals(0, fixture.state.list.firstVisibleItemScrollOffset)
            assertTrue("The source scroll was blocked, so recovery must remain pending", fixture.state.restoring)
            fixture.state.touch.touching = false
        }
        compose.runOnIdle {
            assertFalse(fixture.state.restoring)
            val line = fixture.layout!!.getLineForOffset(200)
            val y = fixture.state.positions.viewport!!.localPositionOf(fixture.coordinates!!, Offset.Zero).y + fixture.layout!!.getLineTop(line)
            assertEquals("Release must retry the actual source restore", 0f, y, 1f)
        }
    }

    @Test fun changingToAHistoricalWindowCannotKeepPersistingTheOldBottomSentinel() {
        val fixture = Fixture("one line", sourcePoint = null)
        compose.setContent { fixture.Content() }
        compose.runOnIdle {
            assertEquals(SavedScroll.Bottom, fixture.saved)
            fixture.hasNewer = true
        }
        compose.runOnIdle {
            assertFalse(fixture.state.follow.isFollowing)
            assertEquals("A visible window tail with newer messages is a read position", "doc", fixture.saved?.anchorId)
            assertNotNull(fixture.saved?.readAnchor)
        }
    }

    private class Fixture(val text: String, sourcePoint: Int?) {
        private val document = ChatDocumentCompiler().compile(DocumentId("s", "doc", PartKey.Body(0)),
            SourceStamp(1, 1, CompletionMode.TERMINAL), DisplayOptions(), text)
        private val row = ChatRow(RowKey("doc", PartKey.Body(0), "body"), RowContentType.PARAGRAPH, 1,
            SourceSpan(0, text.length), GroupDecoration("doc", SurfaceRole.ASSISTANT_BODY, 0, true, true),
            RowPayload.DocumentBlockPayload(document.blocks.single(), document.formulas, text, document))
        private val rows = listOf(row)
        private val messages = listOf(ChatMessage("doc", ChatRole.Assistant, listOf(ChatMessagePart.Text(text))))
        private val initial = sourcePoint?.let { SavedScroll("doc", 0, readAnchor = ReadAnchor("doc", PartKey.Body(0), "body",
            SourceSpan(it, it), viewportOffsetPx = 0, textPosition = true)) }
        val state = MessageTimelineState(ConsumerKey("restore-fixture", 1), rows, initial, null, 24f, 12f)
        var hasNewer by mutableStateOf(false)
        var saved: SavedScroll? = null
        private val store = object : SavedScrollStore {
            override fun get(sessionId: String) = saved
            override fun set(sessionId: String, value: SavedScroll) { saved = value }
            override fun remove(sessionId: String) { saved = null }
        }
        var layout: TextLayoutResult? = null
        var coordinates: LayoutCoordinates? = null

        @Composable fun Content() {
            MioTheme {
                val presentation = PagePresentation(TimelinePresentation(messages, mapOf(document.id to document), rows, revision = 1),
                    emptyMap(), messages, messages, mapOf(document.id to text))
                MessageTimelineEffects(state, "s", rows, presentation, store, hasNewer, 0f, null)
                CompositionLocalProvider(LocalDocumentReadPositions provides state.positions,
                    LocalDocumentReadRowKey provides row.key,
                    LocalDocumentReadAnchor provides state.readRequest?.saved?.readAnchor) {
                    LazyColumn(Modifier.width(240.dp).height(180.dp).onPlaced { state.positions.viewport = it }
                        .chatPageLayout(state.bridge) { state.receipt = it }, state = state.list) {
                        items(rows, key = { it.key.toString() }) { current ->
                            val read = requireNotNull(rememberDocumentReadText(CanonicalSelectionDocument(document, 0), SourceSpan(0, text.length)))
                            Column(Modifier.chatRowPlacement(current, state.bridge, { state.positions.viewport })
                                .onGloballyPositioned { state.positions.placeRow(current, it) }) {
                                Text(text, fontSize = 16.sp, lineHeight = 20.sp,
                                    modifier = read.modifier.onGloballyPositioned { coordinates = it },
                                    onTextLayout = { layout = it; read.onTextLayout(it) })
                            }
                        }
                    }
                }
            }
        }
    }
}
