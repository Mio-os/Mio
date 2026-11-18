package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.Column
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
        compose.setContent {
            MineChatTheme {
                CompositionLocalProvider(LocalMessageInteraction provides interaction) {
                    ReplyBody(slice = null)
                }
            }
        }
        assertCrossParagraphSelection(selectRow(interaction, message.id))
    }

    @Test
    fun restoredChatMarkdownSelectAllStopsAtTheCurrentParagraphRow() {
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
            }
        }
        val selection = selectRow(interaction, rows.single { it.restore == saved }.key(message.id))
        compose.runOnIdle {
            selection.selectAll()
            assertEquals(listOf(paragraphs[2]), selection.selectedTexts.map { it.text })
            assertEquals(paragraphs[2], selectedMessageText(selection.selectedTexts))
        }
    }

    private fun assertCrossParagraphSelection(selection: SelectionState) {
        compose.runOnIdle {
            val from = paragraphs[0].length - 3
            val to = paragraphs[0].length + paragraphs[1].length + 3
            selection.select(TextRange(to, from))
            assertEquals(listOf(paragraphs[0].takeLast(3), paragraphs[1], paragraphs[2].take(3)),
                selection.selectedTexts.map { it.text })
            selection.selectAll()
            assertEquals(paragraphs, selection.selectedTexts.map { it.text })
        }
    }

    private fun selectRow(interaction: MessageInteractionState, rowKey: String): SelectionState = compose.runOnIdle {
        interaction.open(rowKey, IntOffset.Zero)
        interaction.select(interaction.active as MessageInteraction.Menu)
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
