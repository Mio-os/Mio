package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.feature.chat.message.parts.richtext.parseToArtifactCached
import org.jsoup.nodes.Element
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MessageSelectionBoundaryTest {
    @get:Rule val compose = createComposeRule()

    private val paragraphs = (1..6).map { "第${it}段说明如何从正文任意位置开始选择并复制其他段落。" }
    private val markdown = paragraphs.joinToString("\n\n")
    private val message = ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text(markdown)))

    @Test
    fun officialContainerSelectsAcrossSeparateTextNodes() {
        val selection = SelectionState()
        compose.setContent {
            SelectionContainer(state = selection) {
                Column { paragraphs.forEach { BasicText(it) } }
            }
        }
        assertCrossParagraphSelection(selection)
    }

    @Test
    fun unslicedChatMarkdownSelectsAcrossParagraphs() {
        val interaction = MessageInteractionState()
        parseToArtifactCached(markdown, latex = false)
        compose.setContent {
            MineChatTheme {
                CompositionLocalProvider(LocalMessageInteraction provides interaction) {
                    ReplyBody(slice = null)
                }
                MessageInteractionHost(interaction, rememberLazyListState())
            }
        }
        assertCrossParagraphSelection(selectRow(interaction, message.id))
    }

    @Test
    fun selectionFromARestoredParagraphReachesTheWholeMessage() {
        val interaction = MessageInteractionState()
        val artifact = parseToArtifactCached(markdown, latex = false)
        val paragraphIndices = artifact.blocks.indices.filter { (artifact.blocks[it] as? Element)?.normalName() == "p" }
        assertEquals(paragraphs.size, paragraphIndices.size)
        val saved = SavedBodyBlock(0, paragraphIndices[2], 0, 400, 1f, 2f)
        val rows = RestoredBodyPages(saved, artifact.blocks.size, artifact.blockPrefixChars, artifact).slices()
        assertEquals(artifact.blocks.indices.map { it..it }, rows.map { it.range })
        compose.setContent {
            MineChatTheme {
                CompositionLocalProvider(LocalMessageInteraction provides interaction) {
                    Column { rows.forEach { ReplyBody(it) } }
                }
                MessageInteractionHost(interaction, rememberLazyListState())
            }
        }
        assertCrossParagraphSelection(selectRow(interaction, rows.single { it.restore == saved }.key(message.id)))
    }

    @Test
    fun selectAllIncludesOffscreenPartsFullCodeTableAndFormulaText() {
        val code = (1..65).joinToString("\n") { "code line $it" }
        val formula = "\$a+b\$"
        val body = MessageSelectionBody(
            parts = listOf(
                "Opening paragraph.\n\n```text\n$code\n```",
                """
                    | Column | Value |
                    | --- | --- |
                    | Table cell | Data |

                    <details><summary>Details title</summary><p>Hidden paragraph</p></details>

                    End beyond the viewport $formula.
                """.trimIndent(),
            ),
            markdownEnabled = true,
            htmlEnabled = true,
        )
        body.parts.forEach { parseToArtifactCached(it, latex = false) }
        val selection = SelectionState()
        compose.setContent {
            MineChatTheme { MessageBodySelectionContent(body, selection, onDismiss = {}) }
        }
        compose.runOnIdle {
            selection.selectAll()
            val segments = selection.selectedTexts.map { it.text }
            assertEquals("Opening paragraph.", segments.first())
            assertTrue(code in segments)
            assertEquals(1, segments.count { it == "Table cell" })
            assertTrue("Hidden paragraph" in segments)
            assertEquals("End beyond the viewport $formula.", segments.last())
            assertFalse(segments.any { it.startsWith("查看完整代码") })
        }
    }

    private fun assertCrossParagraphSelection(selection: SelectionState) {
        compose.runOnIdle {
            val from = paragraphs[0].length - 3
            val to = paragraphs[0].length + paragraphs[1].length + 3
            val expected = listOf(paragraphs[0].takeLast(3), paragraphs[1], paragraphs[2].take(3))
            selection.select(TextRange(from, to))
            assertEquals(expected, selection.selectedTexts.map { it.text })
            selection.select(TextRange(to, from))
            assertEquals(expected, selection.selectedTexts.map { it.text })
            selection.selectAll()
            assertEquals(paragraphs, selection.selectedTexts.map { it.text })
        }
    }

    private fun selectRow(interaction: MessageInteractionState, rowKey: String): SelectionState = compose.runOnIdle {
        interaction.open(rowKey, IntOffset.Zero)
        interaction.select(interaction.active as MessageInteraction.Menu, MessageSelectionBody(messageBodyTextParts(message.parts), true, false))
        (interaction.active as MessageInteraction.Selecting).selection
    }

    @Composable
    private fun ReplyBody(slice: ReadBodySlice?) {
        CompositionLocalProvider(LocalReadBodySlice provides slice) {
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
