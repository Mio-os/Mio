package com.mine.mio.feature.chat.message

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTextRecoveryTest {
    @Test fun delayedPublicationAndNewLiveSourceHaveDifferentIdentities() {
        val before = row("old")
        val target = row("old" + "\nx".repeat(100))
        val recovery = HomeTextRecovery(before, target)
        recovery.observePublication(before)
        assertTrue(recovery.delayed)
        assertTrue(recovery.pending(before))
        assertTrue(recovery.contains(target))
        assertFalse(recovery.pending(target))
        val live = row((target.parts.single() as ChatMessagePart.Text).content + "new")
        assertFalse(recovery.pending(live))
        assertFalse(recovery.contains(live))
    }

    @Test fun completedRawTargetDoesNotAcknowledgeAnOlderParseOrMovingHeight() {
        val recovery = HomeTextRecovery(row("old"), row("old target"))
        val delivery = recovery.begin()
        recovery.sourceLaidOut(row("old target"))
        delivery.target("old target")
        delivery.natural(200)
        delivery.placed(200)
        delivery.rendered("old")
        assertFalse(recovery.ready)
        delivery.natural(300)
        delivery.rendered("old target")
        assertFalse(recovery.ready)
        delivery.placed(300)
        assertTrue(recovery.ready)
    }

    @Test fun unmountedSourceDoesNotBlockAnOffscreenReturn() {
        val recovery = HomeTextRecovery(row("old"), row("old target"))
        val first = recovery.begin()
        val second = recovery.begin()
        recovery.sourceLaidOut(row("old target"))
        first.release()
        assertFalse(recovery.ready)
        second.release()
        assertTrue(recovery.ready)
    }

    @Test fun newLiveSourceCannotMoveTheAlreadyMeasuredRecoveryTarget() {
        val recovery = HomeTextRecovery(row("old"), row("old target"))
        recovery.sourceLaidOut(row("old target"))
        val delivery = recovery.begin()
        delivery.target("old target")
        delivery.natural(200)
        delivery.placed(40)
        delivery.rendered("old target")
        assertFalse(recovery.ready)
        delivery.natural(900)
        delivery.rendered("old target plus continuously arriving live text")
        delivery.placed(200)
        assertTrue("Reaching the captured target must not wait for the new live height", recovery.ready)
    }

    @Test fun currentSnapshotDoesNotBecomeDelayedOnANewerPublication() {
        val target = row("already ready")
        val recovery = HomeTextRecovery(row("old"), target)
        recovery.observePublication(target)
        recovery.observePublication(row("already ready plus live"))
        assertFalse(recovery.delayed)
    }

    @Test fun rawPublicationCannotResolveAgainstThePreviousLazyLayout() {
        val before = row("old")
        val target = row("old target")
        val recovery = HomeTextRecovery(before, target)
        recovery.observePublication(before)
        recovery.sourceLaidOut(before)
        assertFalse(recovery.pending(target))
        assertFalse("Publishing a new part has no placement receipt yet", recovery.ready)
        val newlyComposedPart = recovery.begin()
        recovery.observePublication(target)
        recovery.sourceLaidOut(target)
        assertFalse("Visible part registration must precede the outer receipt", recovery.ready)
        newlyComposedPart.target("old target")
        newlyComposedPart.natural(80)
        newlyComposedPart.rendered("old target")
        newlyComposedPart.placed(80)
        assertTrue(recovery.ready)
    }

    @Test fun toolCompletionAfterTheCheckpointStillReachesItsSource() {
        val pending = ChatMessagePart.Tool("test", arguments = "{}", running = true, toolCallId = "tool")
        val target = row("text").copy(parts = listOf(pending))
        val finished = target.copy(parts = listOf(pending.copy(content = "result", running = false)))
        val recovery = HomeTextRecovery(null, target)
        assertFalse(recovery.pending(finished))
        assertFalse(recovery.contains(finished))
    }

    @Test fun nextReplyCannotHideACompletedTargetStillInThePublishedWindow() {
        val before = row("old")
        val target = row("old target")
        val next = row("new run").copy(id = "next-reply")
        val recovery = HomeTextRecovery(before, target)
        recovery.observePublication(listOf(before))
        assertTrue(recovery.pending(next))
        recovery.observePublication(listOf(target, next))
        assertFalse(recovery.pending(next))
        recovery.sourceLaidOut(before)
        assertFalse("An old layout cannot acknowledge the newer window", recovery.ready)
        recovery.sourceLaidOut(next)
        assertTrue(recovery.ready)
        assertTrue(recovery.source("reply") === target)
    }

    @Test fun finalNormalizationCannotLeaveTheTargetWaitingAtOldPartIndices() {
        val thinking = ChatMessagePart.Thinking("thought")
        val tool = ChatMessagePart.Tool("run", "result", running = true)
        val target = row("body").copy(parts = listOf(thinking, ChatMessagePart.Text("\n"), tool, ChatMessagePart.Text("body")))
        val final = target.copy(parts = listOf(thinking.copy(finishedAt = 1), tool.copy(running = false), ChatMessagePart.Text("body")))
        val recovery = HomeTextRecovery(null, target)
        recovery.observePublication(final)
        val part = ReadPart("reply", 2)
        assertFalse(recovery.pending(final))
        assertTrue(recovery.includes(part))
        assertTrue(recovery.targetReached(part, final))
    }

    private fun row(text: String) = ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
}
