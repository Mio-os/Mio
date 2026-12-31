package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeReturnSourceSnapshotTest {
    @Test fun captureSeesUnpublishedSourceWithoutFlushingTheProjection() {
        val queued = mutableListOf<() -> Unit>()
        val store = ChatTimelineStore(MutableStateFlow(ChatUiState(sessionId = "session")), queued::add)
        store.onReplyStarted("session", "reply")
        store.submitParts("session", "reply", listOf(ChatMessagePart.Text("old")))
        queued.removeAt(0).invoke()
        val published = store.uiState.value.messages
        assertEquals(listOf(ChatMessagePart.Text("old")), published.single().parts)

        store.submitParts("session", "reply", listOf(ChatMessagePart.Text("old new")))
        val target = store.snapshotMessages("session").single()
        assertEquals(listOf(ChatMessagePart.Text("old new")), target.parts)
        assertEquals(listOf(ChatMessagePart.Text("old")), store.uiState.value.messages.single().parts)

        store.submitParts("session", "reply", listOf(ChatMessagePart.Text("old new live")))
        assertEquals(listOf(ChatMessagePart.Text("old new")), target.parts)
        assertEquals(1, queued.size)
        queued.single().invoke()
        assertEquals(listOf(ChatMessagePart.Text("old new live")), store.uiState.value.messages.single().parts)
    }

    @Test fun statsOnlyFrameDoesNotReplaceExistingSourceWithAnEmptyList() {
        val queued = mutableListOf<() -> Unit>()
        val store = ChatTimelineStore(MutableStateFlow(ChatUiState(sessionId = "session")), queued::add)
        store.onReplyStarted("session", "reply")
        store.submitParts("session", "reply", listOf(ChatMessagePart.Text("old")))
        queued.removeAt(0).invoke()

        store.submitStats("session", "reply", TokenUsage(), GenerationStats())
        assertEquals(listOf(ChatMessagePart.Text("old")), store.snapshotMessages("session").single().parts)
    }
}
