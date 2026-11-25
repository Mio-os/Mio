package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.CanonicalSelectionDocument
import com.mine.mio.feature.chat.message.InlineSelectionBody
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.MessageInteraction
import com.mine.mio.feature.chat.message.MessageInteractionState
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.canonicalSelectedText
import com.mine.mio.feature.chat.message.canonicalSelectedSpan
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.InlineNode
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.document.buildS2ToS3Map
import com.mine.mio.feature.chat.message.document.documentSelectionText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DocumentSelectionContractTest {
    @get:Rule val compose = createComposeRule()

    @Test fun wholeCopyUsesTheExactHtmlDisplayConfiguration() = runBlocking {
        val source = "<div><p>one</p><p>two</p></div>"
        for (enabled in listOf(false, true)) {
            val expected = documentSelectionText(compile(source, enabled))
            assertEquals(expected, wholeMarkdownSelectionText(MessageSelectionBody(
                listOf(source), markdownEnabled = true, latexEnabled = true, htmlEnabled = enabled,
            )))
        }
    }

    @Test fun inlineFormulaIsPartOfTheNativePartialSelectionAndCanonicalOffsets() =
        formulaSelection("Left ${'$'}a+b${'$'} Right\n\nUnselected tail.", "${'$'}a+b${'$'}")

    @Test fun blockFormulaIsPartOfTheNativePartialSelectionAndCanonicalOffsets() =
        formulaSelection("Left\n\n${'$'}${'$'}a+b${'$'}${'$'}\n\nRight\n\nUnselected tail.", "${'$'}${'$'}a+b${'$'}${'$'}")

    @Test fun repeatedTextAroundInlineImageKeepsExactLeafOffsetsAndImageBoundaryAffinity() {
        val doc = inlineFallbackModel("repeat ![ALT](image.png) repeat")
        val canonical = documentSelectionText(doc)
        assertEquals("repeat  repeat", canonical)
        val (owner, selection) = render(doc)
        compose.runOnIdle {
            val native = selection.getSelectableTexts().single()
            assertEquals("repeat ALT repeat", native.text)
            selection.select(TextRange(1, native.length - 1))
            assertEquals(canonical.substring(1, canonical.length - 1), canonicalSelectedText(owner, selection.selectedTexts))
            selection.select(TextRange(8, native.length - 1))
            assertEquals(canonical.substring(7, canonical.length - 1), canonicalSelectedText(owner, selection.selectedTexts))
            selection.select(TextRange(1, 9))
            assertEquals(canonical.substring(1, 7), canonicalSelectedText(owner, selection.selectedTexts))
            selection.select(TextRange(8, 9))
            assertEquals("The image fallback contributes no canonical characters", "", canonicalSelectedText(owner, selection.selectedTexts))
        }
    }

    @Test fun leadingAndTrailingBreaksKeepTheirOwnSelectableCanonicalOffsets() {
        val doc = compile("<p><br>repeat<br>repeat<br></p>", true)
        val canonical = documentSelectionText(doc)
        assertEquals("\nrepeat\nrepeat\n", canonical)
        val (owner, selection) = render(doc)
        compose.runOnIdle {
            val native = selection.getSelectableTexts().single()
            assertEquals(canonical, native.text)
            selection.select(TextRange(0, 1))
            assertEquals("\n", canonicalSelectedText(owner, selection.selectedTexts))
            selection.select(TextRange(native.length, native.length - 1))
            assertEquals("\n", canonicalSelectedText(owner, selection.selectedTexts))
            selection.select(TextRange(9, 12))
            assertEquals(canonical.substring(9, 12), canonicalSelectedText(owner, selection.selectedTexts))
        }
    }

    @Test fun pureInlineImageFallbackHasNoInventedSourceCharacterEndpoint() {
        val doc = inlineFallbackModel("**![ALT](image.png)**")
        assertEquals("", documentSelectionText(doc))
        val (owner, selection) = render(doc)
        compose.runOnIdle {
            assertEquals("ALT", selection.getSelectableTexts().single().text)
            selection.select(TextRange(1, 2))
            assertEquals("", canonicalSelectedText(owner, selection.selectedTexts))
            assertNull("A nontext image fallback has no source character range", canonicalSelectedSpan(owner, selection.selectedTexts))
        }
    }

    private fun formulaSelection(source: String, formula: String) {
        val doc = compile(source, false)
        val canonical = documentSelectionText(doc)
        val (owner, selection) = render(doc)
        compose.runOnIdle {
            val registered = selection.getSelectableTexts()
            assertEquals("Unselected tail.", registered.last().text)
            selection.select(TextRange(1, registered.sumOf { it.length } - registered.last().length - 1))
            val native = selection.selectedTexts.joinToString("\n") { it.text }
            assertTrue("Actual native partial text must include the original formula: $native", formula in native)
            assertFalse("Replacement characters cannot stand for formula source", '\uFFFD' in native)
            assertFalse("The selected range must remain partial", "Unselected tail." in native)
            val resolved = canonicalSelectedText(owner, selection.selectedTexts)
            assertEquals(canonical.substring(1, canonical.indexOf("Unselected tail.") - 2), resolved)
        }
    }

    private fun render(doc: com.mine.mio.feature.chat.message.document.ChatDocument): Pair<MessageInteraction.Selecting, SelectionState> {
        val canonical = documentSelectionText(doc)
        val source = doc.s1Source
        val interaction = MessageInteractionState()
        interaction.open("row", IntOffset.Zero, Offset.Unspecified)
        interaction.select(interaction.active as MessageInteraction.Menu,
            ChatMessage("math", ChatRole.Assistant, listOf(ChatMessagePart.Text(source))),
            MessageSelectionBody(listOf(source), doc.options.markdownEnabled, doc.options.latexEnabled, doc.options.htmlEnabled, canonical))
        val owner = interaction.active as MessageInteraction.Selecting
        val selection = SelectionState()
        compose.setContent {
            MioTheme {
                SelectionContainer(state = selection) {
                    InlineSelectionBody(owner, "row") {
                        CompositionLocalProvider(LocalCanonicalSelectionDocument provides CanonicalSelectionDocument(doc, 0)) {
                            Column(Modifier.width(360.dp)) {
                                doc.blocks.forEach { DocumentBlockView(it, hazeState = null) }
                            }
                        }
                    }
                }
            }
        }
        return owner to selection
    }

    private fun compile(source: String, html: Boolean) = ChatDocumentCompiler.compileCold(
        DocumentId("test", "math", PartKey.Body(0)), SourceStamp(1, 1, CompletionMode.TERMINAL),
        DisplayOptions(markdownEnabled = true, latexEnabled = true, htmlEnabled = html), source,
    )

    // Production now promotes images to real ImageBlocks (ParagraphImageSplitTest).
    // The renderer model can still contain inline fallback nodes; exercise their
    // zero-character selection contract without pretending an alt is a real image.
    private fun inlineFallbackModel(source: String): ChatDocument {
        val compiled = compile(source, false)
        val inlines = compiled.blocks.flatMap { block -> when (block) {
            is DocumentBlock.Paragraph -> block.inlines
            is DocumentBlock.ImageBlock -> listOf(InlineNode.InlineImage(block.src, block.alt,
                compiled.sourceMap.s1ToS2(block.s1Span).span))
            else -> error("Only text/image fixtures are accepted")
        } }
        val blocks = listOf(DocumentBlock.Paragraph("inline-fallback", inlines, s1Span = SourceSpan(0, source.length)))
        return compiled.copy(blocks = blocks, sourceMap = compiled.sourceMap.copy(
            s2ToS3 = buildS2ToS3Map(blocks, compiled.sourceMap.s2ToS3.fromLength)))
    }
}
