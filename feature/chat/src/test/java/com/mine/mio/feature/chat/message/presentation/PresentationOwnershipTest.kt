package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.CompletionMode
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PresentationOwnershipTest {
    @Test fun networkCompletionWaitsForReleasedSourceAndThenPublishesCanonicalTerminal() {
        val cursor = PresentationCursor(ConsumerKey("main", 1))
        val foreground = Any()
        cursor.observeSource("old", false, foreground, liveAppend = false)
        val source = "old" + "new content ".repeat(300)
        var current = cursor.observeSource(source, true, foreground, liveAppend = true)
        assertEquals("old", current.releasedText)
        assertEquals(CompletionMode.TERMINAL, current.sourceStamp.completionMode)
        var frame = 0L
        var count = 0
        while (current.hasBacklog && count++ < 200) {
            assertEquals(CompletionMode.STREAMING_REPAIR, current.payloadStamp.completionMode)
            frame += 16_000_000L
            current = cursor.advancePresentationFrame(frame)
        }
        assertFalse(current.hasBacklog)
        assertEquals(source, current.releasedText)
        assertEquals(CompletionMode.TERMINAL, current.payloadStamp.completionMode)
    }

    @Test fun foregroundRestoreSnapsOneBaselineAndLaterAppendUsesSameCursor() {
        val cursor = PresentationCursor(ConsumerKey("main", 1))
        val firstForeground = Any()
        cursor.observeSource("old", false, firstForeground, false)
        cursor.observeSource("old" + "in flight ".repeat(100), false, firstForeground, true)
        cursor.advancePresentationFrame(16_000_000)
        val source = "old" + "background ".repeat(1000)
        cursor.observeSource(source, true, null, true)
        val returned = cursor.observeSource(source, true, Any(), true)
        assertEquals(source, returned.releasedText)
        assertFalse(returned.hasBacklog)
        assertFalse(returned.animating)
        val foreground = Any()
        cursor.observeSource(source, false, foreground, true)
        val appended = cursor.observeSource(source + "fresh ".repeat(100), false, foreground, true)
        assertEquals(source, appended.releasedText)
        assertTrue(appended.hasBacklog)
        assertTrue(appended.sourceStamp.revision > returned.sourceStamp.revision)
    }

    @Test fun sameLengthReplacementChangesChainWithoutReplayingOldPrefix() {
        val cursor = PresentationCursor(ConsumerKey("main", 1))
        val foreground = Any()
        val previous = cursor.observeSource("AAAA", false, foreground, false)
        val changed = cursor.observeSource("BBBB", false, foreground, true)
        assertEquals("BBBB", changed.releasedText)
        assertTrue(changed.payloadStamp.chainEpoch > previous.payloadStamp.chainEpoch)
        assertTrue(changed.sourceStamp.revision > previous.sourceStamp.revision)
        val terminal = cursor.observeSource("BBBB", true, foreground, true)
        assertEquals(CompletionMode.TERMINAL, terminal.payloadStamp.completionMode)
        assertTrue(terminal.payloadStamp.revision > changed.payloadStamp.revision)
    }

    @Test fun fixedHomeBaselineExcludesLaterSourceAndIsNotReappliedAfterProgress() {
        val cursor = PresentationCursor(ConsumerKey("returned", 2))
        val foreground = Any()
        val baseline = "captured readable source"
        val source = baseline + " arrived after checkpoint".repeat(100)
        val attached = cursor.attachSource(source, true, foreground, false, initialBaseline = baseline)
        assertEquals(baseline, attached.releasedText)
        assertTrue(attached.hasBacklog)
        assertEquals(CompletionMode.STREAMING_REPAIR, attached.payloadStamp.completionMode)
        val advanced = cursor.advancePresentationFrame(16_000_000)
        assertTrue(advanced.releasedText.length > baseline.length)
        val recomposed = cursor.attachSource(source, true, foreground, false, initialBaseline = baseline)
        assertEquals(advanced.releasedText, recomposed.releasedText)
        assertEquals(advanced.payloadStamp, recomposed.payloadStamp)
    }

    @Test fun incompatibleCapturedBaselineStartsWithReplacementSnapshot() {
        val cursor = PresentationCursor(ConsumerKey("returned", 2))
        val current = cursor.attachSource("new version", true, Any(), true, initialBaseline = "old version")
        assertEquals("new version", current.releasedText)
        assertFalse(current.hasBacklog)
        assertFalse(current.animating)
        assertEquals(CompletionMode.TERMINAL, current.payloadStamp.completionMode)
    }

    @Test fun cursorsAreIndependentForEachPartAndConsumerAndReleasedExplicitly() {
        val projector = ChatPresentationProjector()
        val main = ConsumerKey("main", 1)
        val detail = ConsumerKey("detail", 1)
        val first = projector.cursorFor(main, sourceKey = "body-0")
        val second = projector.cursorFor(main, sourceKey = "body-1")
        val other = projector.cursorFor(detail, sourceKey = "body-0")
        first.snapToBaseline(12)
        second.snapToBaseline(24)
        other.snapToBaseline(36)
        projector.releaseCursor(main, "body-0")
        assertEquals(0, projector.cursorFor(main, sourceKey = "body-0").revealedChars)
        assertEquals(24, second.revealedChars)
        assertEquals(36, other.revealedChars)
        projector.releaseConsumer(detail)
        assertEquals(0, projector.cursorFor(detail, sourceKey = "body-0").revealedChars)
    }

    @Test fun sameLengthToolPayloadChangesRevisionButEqualPayloadDoesNot() {
        val projector = ChatPresentationProjector()
        val consumer = ConsumerKey("main", 1)
        val original = ChatMessagePart.Tool("run", content = "AAAA", arguments = "12345", running = true, toolCallId = "call")
        val before = row(projector, consumer, original)
        val equal = row(projector, consumer, original.copy())
        assertEquals(before.payloadRevision, equal.payloadRevision)
        val edited = row(projector, consumer, original.copy(content = "BBBB", arguments = "54321"))
        assertEquals(before.key, edited.key)
        assertTrue(edited.payloadRevision > before.payloadRevision)
        val finished = row(projector, consumer, original.copy(content = "BBBB", arguments = "54321", running = false))
        assertTrue(finished.payloadRevision > edited.payloadRevision)
    }

    @Test fun rawThinkingAndAttachmentVersionsTrackActualPayloadAndKeepConsumersIndependent() {
        val projector = ChatPresentationProjector()
        val main = ConsumerKey("main", 1)
        val detail = ConsumerKey("detail", 1)
        val pairs = listOf(
            ChatMessagePart.Text("AAAA") to ChatMessagePart.Text("BBBB"),
            ChatMessagePart.Thinking("AAAA") to ChatMessagePart.Thinking("AAAA", finishedAt = 99),
            ChatMessagePart.Document("file:///same", "AAAA") to ChatMessagePart.Document("file:///same", "BBBB"),
        )
        for ((before, after) in pairs) {
            val original = row(projector, main, before)
            val alternate = row(projector, detail, after)
            assertEquals(original.payloadRevision, row(projector, main, before).payloadRevision)
            val changed = row(projector, main, after)
            assertEquals(original.key, changed.key)
            assertTrue(changed.payloadRevision > original.payloadRevision)
            assertEquals(alternate.payloadRevision, row(projector, detail, after).payloadRevision)
        }
    }

    private fun row(projector: ChatPresentationProjector, consumer: ConsumerKey, part: ChatMessagePart): ChatRow =
        projector.projectRows(listOf(ChatMessage("message", ChatRole.Assistant, listOf(part))), emptyMap(), "session",
            consumerKey = consumer).single { it.contentType != RowContentType.HEADER && it.contentType != RowContentType.FOOTER }
}
