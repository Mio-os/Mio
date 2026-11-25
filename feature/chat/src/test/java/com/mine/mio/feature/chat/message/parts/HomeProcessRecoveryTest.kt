package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.snapshots.Snapshot
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.HomeTextRecovery
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomeProcessRecoveryTest {
    @Test fun oldBaselineCannotConsumeTheTargetAndNewLiveCannotExtendIt() = runTest {
        val recovery = recovery()
        val owner = HomeProcessRecovery(recovery.begin())
        val motion = HomeProcessMotion(owner)
        val job = launch { owner.consumePlacements() }
        motion.natural(40)
        motion.placed(40)
        owner.placed(false)
        runCurrent()
        assertFalse(recovery.ready)
        owner.sourcePublished = true
        motion.natural(200)
        motion.placed(40)
        owner.placed(true)
        runCurrent()
        assertFalse(recovery.ready)
        motion.natural(900)
        motion.placed(200)
        runCurrent()
        assertTrue(recovery.ready)
        job.join()
    }

    @Test fun sameHeightAsyncReadinessRequestsItsOwnPlacementAndCompletes() = runTest {
        val recovery = recovery()
        val owner = HomeProcessRecovery(recovery.begin())
        val release = checkNotNull(owner.readiness.register(false))
        var placements = 0
        owner.requestMeasurement = { placements++; owner.placed(true) }
        val job = launch { owner.consumePlacements() }
        owner.placed(true)
        runCurrent()
        assertFalse(recovery.ready)
        release()
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertTrue("Ready must wake the owner without another text or geometry update", placements > 0)
        assertTrue(recovery.ready)
        job.join()
    }

    @Test fun oldFormattedPreviewCannotAcknowledgeNewToolSource() = runTest {
        val recovery = recovery()
        val owner = HomeProcessRecovery(recovery.begin()).also { it.sourcePublished = true }
        val motion = HomeProcessMotion(owner).also { it.sourceReady = false }
        val job = launch { owner.consumePlacements() }
        motion.natural(40)
        motion.placed(40)
        owner.placed(true)
        runCurrent()
        assertFalse(recovery.ready)
        motion.sourceReady = true
        motion.natural(240)
        motion.placed(80)
        runCurrent()
        assertFalse(recovery.ready)
        motion.placed(240)
        runCurrent()
        assertTrue(recovery.ready)
        job.join()
    }

    private fun recovery(): HomeTextRecovery {
        val target = ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Thinking("target")))
        return HomeTextRecovery(null, target).also { it.sourceLaidOut(target) }
    }
}
