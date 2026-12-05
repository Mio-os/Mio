package com.mine.mio.feature.chat.message

import org.junit.Assert.assertEquals
import org.junit.Test

// 列表滚动唯一状态机（ScrollPhase）优先级与互斥契约单测（纯 Kotlin，零 UI 依赖）。
class ScrollPhaseStateMachineTest {

    private fun follow(following: Boolean = true): FollowState =
        FollowState(detachBandPx = 24f, attachBandPx = 12f).apply {
            if (!following) startDetached("test")
        }

    @Test
    fun environmentBlocksTakeStrictPrecedenceOverDraggingAndIntent() {
        val f = follow(true)
        assertEquals(
            ScrollPhase.Blocked(ScrollBlockReason.Background),
            resolveScrollPhase(ScrollEnvironment(foreground = false, hasNewer = true, rowsPending = true), f, true, true, true, true, true),
        )
        assertEquals(
            ScrollPhase.Blocked(ScrollBlockReason.NewerPages),
            resolveScrollPhase(ScrollEnvironment(foreground = true, hasNewer = true, rowsPending = true), f, true, true, true, true, true),
        )
        assertEquals(
            ScrollPhase.Blocked(ScrollBlockReason.PendingRows),
            resolveScrollPhase(ScrollEnvironment(foreground = true, hasNewer = false, rowsPending = true), f, true, true, true, true, true),
        )
        val restoring = FollowState(24f, 12f).apply { restoreRead(wasFollowing = true) }
        assertEquals(
            ScrollPhase.Blocked(ScrollBlockReason.HomeRecovery),
            resolveScrollPhase(ScrollEnvironment(pendingTail = true), restoring, true, true, true, true, true),
        )
    }

    @Test
    fun userDraggingAndTransitionsPreemptAutoFollowAndBottomJump() {
        val f = follow(true)
        assertEquals(
            ScrollPhase.UserDragging,
            resolveScrollPhase(ScrollEnvironment(), f, touching = true, userScrolling = false, expanding = true, programmaticPinning = true, requestedBottom = true),
        )
        assertEquals(
            ScrollPhase.UserDragging,
            resolveScrollPhase(ScrollEnvironment(), f, touching = false, userScrolling = true, expanding = true, programmaticPinning = true, requestedBottom = true),
        )
        assertEquals(
            ScrollPhase.Transitioning,
            resolveScrollPhase(ScrollEnvironment(), f, touching = false, userScrolling = false, expanding = true, programmaticPinning = false, requestedBottom = true),
        )
        assertEquals(
            ScrollPhase.Transitioning,
            resolveScrollPhase(ScrollEnvironment(), f, touching = false, userScrolling = false, expanding = false, programmaticPinning = true, requestedBottom = true),
        )
    }

    @Test
    fun jumpingFollowingAndReadingAreMutuallyExclusive() {
        val following = follow(true)
        val detached = follow(false)
        assertEquals(
            ScrollPhase.JumpingToBottom,
            resolveScrollPhase(ScrollEnvironment(autoScrollEnabled = false), detached, false, false, false, false, requestedBottom = true),
        )
        assertEquals(
            ScrollPhase.Following,
            resolveScrollPhase(ScrollEnvironment(autoScrollEnabled = true), following, false, false, false, false, requestedBottom = false),
        )
        assertEquals(
            ScrollPhase.Reading,
            resolveScrollPhase(ScrollEnvironment(autoScrollEnabled = false), following, false, false, false, false, requestedBottom = false),
        )
        assertEquals(
            ScrollPhase.Reading,
            resolveScrollPhase(ScrollEnvironment(autoScrollEnabled = true), detached, false, false, false, false, requestedBottom = false),
        )
    }
}
