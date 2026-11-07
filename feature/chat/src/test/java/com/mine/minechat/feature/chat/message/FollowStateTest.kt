package com.mine.minechat.feature.chat.message

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 跟随态机（反转布局）：翻过原点/越带脱离、回带复跟、带间滞回不翻转、显式回底强制复跟。
class FollowStateTest {

    private fun state() = FollowState(detachBandPx = 72f, attachBandPx = 36f)

    @Test
    fun startsFollowing() {
        assertTrue(state().isFollowing)
    }

    @Test
    fun scrolledPastOriginDetaches() {
        val s = state()
        s.onScrollPosition(1, 0f)
        assertEquals(FollowMode.Detached, s.mode)
        assertFalse(s.isFollowing)
    }

    @Test
    fun offsetBeyondDetachBandDetaches() {
        val s = state()
        s.onScrollPosition(0, 200f)
        assertEquals(FollowMode.Detached, s.mode)
    }

    @Test
    fun returnsIntoAttachBandFollows() {
        val s = state()
        s.onScrollPosition(1, 0f)
        s.onScrollPosition(0, 36f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun hysteresisKeepsModeBetweenBands() {
        val s = state()
        s.onScrollPosition(0, 200f)
        s.onScrollPosition(0, 50f)
        assertEquals(FollowMode.Detached, s.mode)
        s.onScrollPosition(0, 0f)
        s.onScrollPosition(0, 50f)
        assertEquals(FollowMode.Following, s.mode)
    }

    @Test
    fun originIsFollowing() {
        val s = state()
        s.onScrollPosition(0, 0f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun explicitFollowWins() {
        val s = state()
        s.onScrollPosition(1, 0f)
        s.follow()
        assertTrue(s.isFollowing)
    }

    @Test
    fun restoredHistoryStartsDetached() {
        val s = state()
        s.startDetached()
        assertEquals(FollowMode.Detached, s.mode)
        s.onScrollPosition(0, 0f)
        assertTrue(s.isFollowing)
    }
}
