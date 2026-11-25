package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class HomeReturnSourceSnapshotTest {
    @Test fun captureSeesUnpublishedSourceWithoutFlushingTheProjection() {
        val live = MutableStateFlow<Map<String, LiveGeneration>>(emptyMap())
        val queued = mutableListOf<() -> Unit>()
        val writer = ChatTimelineWriter(live, queued::add)
        writer.register(LiveGeneration("reply", "session", parts = listOf(ChatMessagePart.Text("old"))))
        val published = live.value
        writer.updateParts("reply", listOf(ChatMessagePart.Text("old new")))
        val target = writer.sourceSnapshot("session")
        assertEquals(listOf(ChatMessagePart.Text("old new")), target?.parts)
        assertSame(published, live.value)
        writer.updateParts("reply", listOf(ChatMessagePart.Text("old new live")))
        assertEquals(listOf(ChatMessagePart.Text("old new")), target?.parts)
        assertEquals(1, queued.size)
        queued.single().invoke()
        assertEquals(listOf(ChatMessagePart.Text("old new live")), live.value["reply"]?.parts)
    }

    @Test fun statsOnlyFrameDoesNotReplaceExistingSourceWithAnEmptyList() {
        val live = MutableStateFlow<Map<String, LiveGeneration>>(emptyMap())
        val writer = ChatTimelineWriter(live) { }
        val original = LiveGeneration("reply", "session", parts = listOf(ChatMessagePart.Text("old")))
        writer.register(original)
        writer.updateLiveStats("reply", TokenUsage(), GenerationStats())
        assertSame(original, writer.sourceSnapshot("session"))
    }
}
