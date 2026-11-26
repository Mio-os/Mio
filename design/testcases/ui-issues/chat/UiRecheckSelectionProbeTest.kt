package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.render.MarkdownDocumentBlock
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.parts.richtext.wholeMarkdownSelectionText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Replays the archived selection failures against today's public production renderer.
// All selected content is composed. No UI/handheld device or physical handles are driven.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiRecheckSelectionProbeTest {
    @get:Rule val compose = createComposeRule()
    private val selection = SelectionState()

    @Test fun partialParagraphSelectionRetainsInlineFormulaText() {
        val artifact = parseToArtifactCached("Left ${'$'}a+b${'$'} Right\n\nUnselected tail.", true)
        assertTrue((artifact.blocks.first() as DocumentBlock.Paragraph).inlines.any { it is InlineNode.InlineMath })
        show(artifact.blocks)
        compose.runOnIdle {
            val registered = selection.getSelectableTexts()
            assertTrue("The paragraph and unselected tail must both actually be registered", registered.size >= 2)
            val first = registered.first()
            selection.select(TextRange(0, first.length))
            val copied = selection.selectedTexts.joinToString("\n") { it.text }
            println("INLINE_PARTIAL_COPY=[$copied]")
            assertTrue("Composed partial paragraph loses inline formula: [$copied]", "a+b" in copied)
        }
    }

    @Test fun composedPartialSelectionAcrossBlockFormulaRetainsFormulaText() {
        val artifact = parseToArtifactCached("Left\n\n${'$'}${'$'}a+b${'$'}${'$'}\n\nRight\n\nUnselected tail.", true)
        assertTrue("The real parser must have produced a formula block", artifact.blocks.any { it is DocumentBlock.MathBlock })
        show(artifact.blocks)
        compose.runOnIdle {
            val registered = selection.getSelectableTexts()
            assertTrue(registered.size >= 3)
            val tail = registered.last()
            assertTrue(tail.text.contains("Unselected tail"))
            selection.select(TextRange(0, registered.sumOf { it.length } - tail.length))
            val copied = selection.selectedTexts.joinToString("\n") { it.text }
            println("BLOCK_PARTIAL_COPY=[$copied]")
            assertTrue("Composed partial range loses block formula: [$copied]", "a+b" in copied)
        }
    }

    @Test fun htmlDisabledFullCopyMatchesActualDisplayedParagraphs() = runBlocking {
        val source = "<div><p>one</p><p>two</p></div>"
        show(parseToArtifactCached(source, false).blocks)
        val actual = compose.runOnIdle { selection.getSelectableTexts().joinToString("\n") { it.text } }
        assertTrue("Both real paragraphs must have been displayed", "one" in actual && "two" in actual)
        assertEquals(actual, wholeMarkdownSelectionText(MessageSelectionBody(listOf(source), true, false)))
    }

    @Test fun htmlDisabledDetailsFullCopyMatchesActualDisplayedContent() = runBlocking {
        val source = "<details><summary>Title</summary><p>one</p><p>two</p></details>"
        show(parseToArtifactCached(source, false).blocks)
        val actual = compose.runOnIdle { selection.getSelectableTexts().joinToString("\n") { it.text } }
        assertTrue("Title and details body must really be displayed", "Title" in actual && "one" in actual && "two" in actual)
        assertEquals(actual, wholeMarkdownSelectionText(MessageSelectionBody(listOf(source), true, false)))
    }

    private fun show(blocks: List<DocumentBlock>) {
        compose.setContent {
            MioTheme {
                SelectionContainer(state = selection) {
                    Column(Modifier.width(360.dp)) {
                        blocks.forEach { MarkdownDocumentBlock(it, hazeState = null, htmlEnabled = false) }
                    }
                }
            }
        }
        compose.waitForIdle()
    }
}
