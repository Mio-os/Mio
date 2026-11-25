package com.mine.mio.feature.chat.message

import android.content.ClipData
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.SourceSpan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CanonicalNativeSelectionTest {
    @get:Rule val compose = createComposeRule()
    private val rows = (0..35).map { "repeat repeat $it: repeated native selectable text." }
    private val document = rows.joinToString("\n")
    private val starts = rows.runningFold(0) { offset, text -> offset + text.length + 1 }.dropLast(1)
    private val state = MessageInteractionState()
    private val list = LazyListState()
    private val composed = mutableSetOf<Int>()
    private lateinit var scope: CoroutineScope
    private lateinit var clipboard: Clipboard
    private var copied = ""

    @Test fun clippedNativeEndpointsCopyTheExactPartialDocumentAcrossAnUncomposedMiddle() {
        val owner = owner(document)
        compose.setContent {
            scope = rememberCoroutineScope()
            val original = LocalClipboard.current
            val recording = remember(original) {
                object : Clipboard by original {
                    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                        copied = clipEntry?.clipData?.getItemAt(0)?.text.toString()
                    }
                }
            }
            val adapter = remember(recording) { NativeMessageSelectionAdapter(recording, null, null, state, "Select all") }
            SideEffect { clipboard = adapter.clipboard }
            NativeMessageSelection(state) {
                LazyColumn(Modifier.height(150.dp), state = list) {
                    itemsIndexed(rows, key = { index, _ -> "row-$index" }) { index, raw ->
                        DisposableEffect(index) { composed += index; onDispose { composed -= index } }
                        CompositionLocalProvider(LocalCanonicalSelectionSpan provides SourceSpan(starts[index], starts[index] + raw.length)) {
                            InlineSelectionBody(owner, "row-$index") {
                                val text = buildAnnotatedString {
                                    append(raw)
                                    addStringAnnotation("test.row", index.toString(), 0, length)
                                }
                                val selectable = inlineSelectionText(text)
                                BasicText(selectable?.text ?: text, Modifier.height(65.dp).then(selectable?.modifier ?: Modifier),
                                    onTextLayout = selectable?.onTextLayout ?: {})
                            }
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            state.selection.select(TextRange(2, 7))
            scope.launch { list.scrollToItem(rows.lastIndex) }
        }
        compose.waitForIdle()
        var end = 0
        compose.runOnIdle {
            val registered = state.selection.getSelectableTexts()
            val ids = registered.map { it.getStringAnnotations("test.row", 0, it.length).first().item.toInt() }
            assertEquals(0, ids.first())
            assertEquals(rows.lastIndex, ids.last())
            assertFalse("Middle must really remain uncomposed", 15 in composed)
            assertFalse("Middle must not be registered natively", 15 in ids)
            assertTrue(registered.size < rows.size)
            end = starts[ids.last()] + registered.last().length - 3
            state.selection.select(TextRange(2, registered.sumOf { it.length } - 3))
            assertTrue("Native selected fragments alone must omit the uncomposed gap",
                state.selection.selectedTexts.sumOf { it.length } < end - 2)
        }
        runBlocking { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("partial", "native fragments"))) }
        assertEquals(document.substring(2, end), copied)
        assertFalse("This is a partial selection, not a select-all override", copied == document)
        compose.runOnIdle {
            val length = state.selection.getSelectableTexts().sumOf { it.length }
            state.selection.select(TextRange(length - 3, 2))
        }
        runBlocking { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("reverse", "native fragments"))) }
        assertEquals(document.substring(2, end), copied)
        compose.runOnIdle { scope.launch { list.scrollToItem(15) } }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue("The middle must now actually compose", 15 in composed)
            assertTrue("Newly mounted content inside the same range must be selected natively",
                state.selection.selectedTexts.any { rows[15] in it.text })
            // A later handle edit owns a new source range. Re-registering another
            // middle row must not replay the older broad range over that edit.
            state.selection.select(TextRange(3, 8))
            scope.launch { list.scrollToItem(20) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(20 in composed)
            assertEquals(document.substring(3, 8), canonicalSelectedText(owner, state.selection.selectedTexts))
            assertFalse(state.selection.selectedTexts.any { rows[20] in it.text })
            owner.selectAll(state.selection)
            assertTrue(owner.isWhole(state.selection))
            state.selection.select(TextRange(4, 9))
            assertFalse("A real partial range must supersede the earlier select-all", owner.isWhole(state.selection))
            scope.launch { list.scrollToItem(25) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(document.substring(4, 9), canonicalSelectedText(owner, state.selection.selectedTexts))
            assertFalse(state.selection.selectedTexts.any { rows[25] in it.text })
        }
    }

    @Test fun canonicalOffsetsRejectWrongSourceAndAnOldSelectionOwner() {
        val first = owner("repeat repeat")
        val exact = canonicalSelectionAnnotations(AnnotatedString("repeat"), first, SourceSpan(7, 13))
        assertEquals("epea", canonicalSelectedText(first, listOf(exact.subSequence(1, 5))))
        val second = owner("repeat repeat")
        assertNull(canonicalSelectedText(second, listOf(exact.subSequence(1, 5))))
        val wrong = canonicalSelectionAnnotations(AnnotatedString("different"), second, SourceSpan(0, 9))
        assertNull(canonicalSelectedText(second, listOf(wrong)))
    }

    @Test fun canonicalBodyOwnershipSurvivesToolMetadataAndClosesWhenDisplayConfigurationChanges() {
        val body = MessageSelectionBody(listOf("stable body"), true, true, false, "stable body")
        var message by mutableStateOf(ChatMessage("message", ChatRole.Assistant,
            listOf(ChatMessagePart.Text("stable body"), ChatMessagePart.Tool("tool", running = true))))
        var bodies by mutableStateOf(mapOf(message.id to body))
        state.open("row", IntOffset.Zero, Offset.Unspecified)
        state.select(state.active as MessageInteraction.Menu, message, body)
        val selecting = state.active
        compose.setContent { KeepInlineSelectionOnCurrentMessage(state, listOf(message), bodies) }
        compose.runOnIdle {
            message = message.copy(parts = listOf(ChatMessagePart.Text("stable body"), ChatMessagePart.Tool("tool", "done", running = false)))
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertSame("Unrelated tool state is not a new selected document", selecting, state.active)
            bodies = mapOf(message.id to body.copy(htmlEnabled = true))
        }
        compose.waitForIdle()
        compose.runOnIdle { assertNull("A changed display document must release the old owner", state.active) }
    }

    private fun owner(text: String): MessageInteraction.Selecting {
        val message = ChatMessage("message", ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
        state.open("row-0", IntOffset.Zero, Offset.Unspecified)
        state.select(state.active as MessageInteraction.Menu, message,
            MessageSelectionBody(listOf(text), markdownEnabled = false, latexEnabled = false, canonicalText = text))
        return state.active as MessageInteraction.Selecting
    }
}
