package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.document.*
import com.mine.mio.feature.chat.message.parts.richtext.DocumentBlockView
import com.mine.mio.feature.chat.message.presentation.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DocumentReadTransferTest {
    @get:Rule val compose = createComposeRule()

    @Test fun unchangedPrefixRebindsRealCachedLayoutWithoutAnotherTextCallback() {
        val prefix = (1..80).joinToString(" ") { "word$it" }
        val compiler = ChatDocumentCompiler()
        fun compile(text: String, revision: Long) = compiler.compile(DocumentId("s", "doc", PartKey.Body(0)),
            SourceStamp(1, revision, CompletionMode.STREAMING_REPAIR), DisplayOptions(), text)
        var doc by mutableStateOf(compile(prefix, 1))
        var base by mutableStateOf(0)
        var font by mutableStateOf(16)
        var deliveries = 0
        var current: ChatRow? = null
        val positions = DocumentReadPositions()
        val anchor = ReadAnchor("doc", PartKey.Body(0), "body", SourceSpan(100, 100), textPosition = true)
        compose.setContent {
            MioTheme {
                val row = row(doc, doc.blocks.first())
                current = row
                val style = LocalTextStyle.current.copy(fontSize = font.sp, lineHeight = (font + 4).sp)
                val input = AnnotatedString(prefix)
                CompositionLocalProvider(LocalDocumentReadPositions provides positions, LocalDocumentReadRowKey provides row.key) {
                    val hook = requireNotNull(rememberDocumentReadText(CanonicalSelectionDocument(doc, base),
                        SourceSpan(base, base + prefix.length), input, style))
                    Box(Modifier.width(240.dp).onPlaced { positions.viewport = it }) {
                        Column(Modifier.onGloballyPositioned { positions.placeRow(row, it) }) {
                            Text(input, style = style, modifier = hook.modifier, onTextLayout = {
                                // Compose may reuse an unchanged paragraph's result. No later callback
                                // is forwarded: only the first real layout is available to the store.
                                if (deliveries == 0) { deliveries++; hook.onTextLayout(it) }
                            })
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertEquals(1, deliveries)
            assertNotNull(positions.offsetFor(anchor, current!!))
            doc = compile(prefix + "\n\nA later independent paragraph", 2)
            base = 37
        }
        compose.runOnIdle {
            assertEquals(1, deliveries)
            assertNotNull("Unchanged prefix keeps the real layout across document revision and message base changes",
                positions.offsetFor(anchor, current!!))
            font = 24
        }
        compose.runOnIdle {
            assertNull("Changed typography requires fresh layout evidence; old pixels cannot be rebound",
                positions.offsetFor(anchor, current!!))
        }
    }

    @Test fun coldDetailsSourceAnchorOpensItsBodyAndProducesActualTextGeometry() {
        val source = "<details><summary>Summary</summary><p>Hidden body words for a source anchor.</p></details>"
        val doc = ChatDocumentCompiler().compile(DocumentId("s", "doc", PartKey.Body(0)),
            SourceStamp(1, 1, CompletionMode.TERMINAL), DisplayOptions(), source)
        val block = doc.blocks.single() as DocumentBlock.Details
        assertFalse(block.openByDefault)
        val row = row(doc, block)
        val point = source.indexOf("body words")
        val anchor = ReadAnchor("doc", PartKey.Body(0), block.blockId, SourceSpan(point, point), textPosition = true)
        val positions = DocumentReadPositions()
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalCanonicalSelectionDocument provides CanonicalSelectionDocument(doc, 0),
                    LocalDocumentReadPositions provides positions, LocalDocumentReadRowKey provides row.key,
                    LocalDocumentReadAnchor provides anchor) {
                    Box(Modifier.width(240.dp).onPlaced { positions.viewport = it }) {
                        Column(Modifier.onGloballyPositioned { positions.placeRow(row, it) }) { DocumentBlockView(block, null) }
                    }
                }
            }
        }
        assertTrue("Source-targeted folded content must actually be composed", compose.onAllNodesWithText("Hidden body words", substring = true).fetchSemanticsNodes().isNotEmpty())
        compose.runOnIdle {
            assertNotNull("Outer restore can resolve the source point instead of waiting forever for collapsed text", positions.offsetFor(anchor, row))
        }
    }

    private fun row(doc: ChatDocument, block: DocumentBlock) = ChatRow(RowKey("doc", PartKey.Body(0), "body"),
        RowContentType.PARAGRAPH, doc.stamp.revision, block.s1Span,
        GroupDecoration("doc", SurfaceRole.ASSISTANT_BODY, 0, true, true),
        RowPayload.DocumentBlockPayload(block, doc.formulas, doc.s1Source, doc))
}
