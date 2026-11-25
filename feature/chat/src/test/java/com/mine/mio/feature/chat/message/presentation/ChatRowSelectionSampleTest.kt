package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.MessageInteraction
import com.mine.mio.feature.chat.message.MessageInteractionState
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 机器只验证真实组件的注册、选择文本、pin 与卸载；原生手柄及跨未组合中段仍须人工验收。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatRowSelectionSampleTest {
    @get:Rule val compose = createComposeRule()
    private val fixture = SelectionRows()
    private val state = MessageInteractionState()
    private val list = LazyListState()
    private val inventory = SelectionInventory()
    private lateinit var scope: CoroutineScope
    private var mounted by mutableStateOf(true)

    @Test
    fun `composed real ChatRows select forward and reverse across parts with same screen isolation`() {
        mount()
        activate()
        compose.runOnIdle {
            val visible = list.layoutInfo.visibleItemsInfo.map { it.key }.toSet()
            assertTrue(fixture.neighbour.key.toString() in visible)
            assertTrue(fixture.header.key.toString() in visible)
            assertTrue(fixture.first.key in inventory.composed)
            assertTrue(fixture.second.key in inventory.composed)
            assertEquals(setOf(PartKey.Body(0), PartKey.Body(1)), setOf(fixture.first.key.partKey, fixture.second.key.partKey))
            assertFalse(fixture.neighbour.text in registeredTexts())
            assertFalse(fixture.header.text in registeredTexts())
            val from = fixture.first.text.length - 4
            val to = fixture.first.text.length + 5
            state.selection.select(TextRange(from, to))
            val expected = listOf(fixture.first.text.takeLast(4), fixture.second.text.take(5))
            assertEquals(expected, selectedTexts())
            state.selection.select(TextRange(to, from))
            assertEquals(expected, selectedTexts())
            assertEquals(listOf(fixture.first.key, fixture.second.key), selectedRowKeys())
        }
    }

    @Test
    fun `select all then programmatic partial range clears complete source override`() {
        mount()
        activate()
        compose.runOnIdle {
            val owner = state.active as MessageInteraction.Selecting
            owner.selectAll(state.selection)
            assertTrue(owner.isWhole(state.selection))
            assertTrue(registeredTexts().size < fixture.bodyRows.size)
            state.selection.select(TextRange(1, 6))
            assertEquals(listOf(fixture.first.text.substring(1, 6)), selectedTexts())
            assertFalse(owner.isWhole(state.selection))
        }
    }

    @Test
    fun `programmatic scroll records native pin and closing releases offscreen rows`() {
        mount()
        activate()
        compose.runOnIdle { state.selection.select(TextRange(1, fixture.first.text.length + 5)) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue("native selectable must pin its real Lazy row", inventory.pins.values.sum() > 0)
            scope.launch { list.scrollToItem(25) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertFalse(fixture.first.key.toString() in list.layoutInfo.visibleItemsInfo.map { it.key })
            assertTrue("selected offscreen row stays composed while pinned", fixture.first.key in inventory.composed)
            assertTrue(fixture.first.text in registeredTexts())
            assertTrue(selectedTexts().isNotEmpty())
            state.close(state.active!!)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertNull(state.active)
            assertTrue(selectedTexts().isEmpty())
            assertEquals(0, inventory.pins.values.sum())
            assertFalse("closing must release selected offscreen row", fixture.first.key in inventory.composed)
        }
    }

    @Test
    fun `uncomposed middle is absent from public selectable space and is not offscreen partial proof`() {
        mount()
        activate()
        compose.runOnIdle {
            state.selection.select(TextRange(1, 6))
            scope.launch { list.scrollToItem(25) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val middle = fixture.bodyRows[10]
            assertFalse(middle.key in inventory.composed)
            assertFalse(middle.text in registeredTexts())
            assertFalse(middle.key.toString() in list.layoutInfo.visibleItemsInfo.map { it.key })
            val keys = registeredRowKeys()
            assertTrue(fixture.first.key in keys)
            assertTrue(keys.any { fixture.bodyRows.indexOfFirst { row -> row.key == it } > 20 })
            // select(TextRange) indexes registered texts, not this absent source row.
            // No synthesized endpoints, complete-source override or substring search may turn this into M1 PASS.
            assertTrue(keys.size < fixture.bodyRows.size)
            state.selection.select(TextRange(1, registeredTexts().sumOf(String::length) - 1))
            assertTrue(fixture.first.key in selectedRowKeys())
            assertTrue(keys.last() in selectedRowKeys())
            assertFalse(middle.key in selectedRowKeys())
            mounted = false
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertNull(state.active)
            assertTrue(state.selection.selectedTexts.isEmpty())
            assertTrue(inventory.composed.isEmpty())
            assertEquals(0, inventory.pins.values.sum())
        }
    }

    private fun mount() {
        compose.setContent {
            MioTheme {
                val currentScope = rememberCoroutineScope()
                SideEffect { scope = currentScope }
                if (mounted) ChatRowSelectionSample(
                    fixture.rows, fixture.messages, fixture.bodies, list, state,
                    modifier = Modifier.width(360.dp).height(192.dp),
                    rowModifier = { Modifier.height(32.dp) },
                    rowDecoration = { row, content -> inventory.Track(row, content) },
                )
            }
        }
    }

    private fun activate() {
        compose.runOnIdle {
            state.open(fixture.first.key.toString(), IntOffset.Zero, Offset.Unspecified)
            state.select(state.active as MessageInteraction.Menu, fixture.message, fixture.bodies.getValue("m1"))
        }
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle {
            assertNotNull(state.active as? MessageInteraction.Selecting)
            assertEquals("initial geometry and placement lifecycle must really run", listOf("Alpha"), selectedTexts())
        }
    }

    private fun registeredTexts() = state.selection.getSelectableTexts().map { it.text }
    private fun selectedTexts() = state.selection.selectedTexts.map { it.text }
    private fun registeredRowKeys() = state.selection.getSelectableTexts().map(::rowKeyOf)
    private fun selectedRowKeys() = state.selection.selectedTexts.map(::rowKeyOf)
    private fun rowKeyOf(text: androidx.compose.ui.text.AnnotatedString): RowKey {
        val id = text.getStringAnnotations(ChatRowSelectionId, 0, text.length).single().item
        return fixture.rows.single { it.key.toString() == id }.key
    }
}

private val ChatRow.text: String get() = when (val value = payload) {
    is RowPayload.PlainTextPayload -> value.text
    is RowPayload.ChromePayload -> value.tag
    else -> error("Unexpected fixture payload")
}

private class SelectionRows {
    val neighbour = plain("m0", 0, 0, "Neighbour visible.")
    val header = ChatRow(RowKey("m1", PartKey.Body(0), "header"), RowContentType.HEADER, 1,
        SourceSpan.EMPTY, decoration("m1", SurfaceRole.NONE), RowPayload.ChromePayload("Header visible."))
    val first = plain("m1", 0, 0, "Alpha common common tail.")
    private val tailTexts = listOf("Bravo common common tail.") + (2..34).map { "Row $it common common tail." }
    val bodyRows = listOf(first) + buildList {
        var offset = 0
        tailTexts.forEachIndexed { index, text ->
            add(plain("m1", 1, index, text, offset))
            offset += text.length + 2
        }
    }
    val second get() = bodyRows[1]
    val rows = listOf(neighbour, header) + bodyRows
    val message = ChatMessage("m1", ChatRole.Assistant, listOf(
        ChatMessagePart.Text(first.text), ChatMessagePart.Text(bodyRows.drop(1).joinToString("\n\n") { it.text }),
    ))
    val messages = listOf(ChatMessage("m0", ChatRole.Assistant, listOf(ChatMessagePart.Text(neighbour.text))), message)
    val bodies = messages.associate { message -> message.id to MessageSelectionBody(
        message.parts.filterIsInstance<ChatMessagePart.Text>().map { it.content }, false, false,
    ) }

    private fun plain(id: String, part: Int, slot: Int, text: String, start: Int = 0) = ChatRow(
        RowKey(id, PartKey.Body(part), "block-$slot"), RowContentType.PARAGRAPH, 1,
        SourceSpan(start, start + text.length), decoration(id, SurfaceRole.ASSISTANT_BODY), RowPayload.PlainTextPayload(text),
    )

    private fun decoration(id: String, role: SurfaceRole) = GroupDecoration(id, role, 0, true, true)
}

private class SelectionInventory {
    val composed = linkedSetOf<RowKey>()
    val pins = mutableMapOf<RowKey, Int>()

    @Composable
    fun Track(row: ChatRow, content: @Composable () -> Unit) {
        val parent = checkNotNull(LocalPinnableContainer.current) { "Track must wrap an actual Lazy item" }
        val tracked = remember(row.key, parent) {
            object : PinnableContainer {
                override fun pin(): PinnableContainer.PinnedHandle {
                    val original = parent.pin()
                    pins[row.key] = pins.getOrDefault(row.key, 0) + 1
                    return object : PinnableContainer.PinnedHandle {
                        override fun release() {
                            pins[row.key] = pins.getValue(row.key) - 1
                            original.release()
                        }
                    }
                }
            }
        }
        DisposableEffect(row.key) {
            composed += row.key
            onDispose { composed -= row.key }
        }
        CompositionLocalProvider(LocalPinnableContainer provides tracked, content = content)
    }
}
