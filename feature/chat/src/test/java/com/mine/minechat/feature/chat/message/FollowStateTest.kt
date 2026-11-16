package com.mine.minechat.feature.chat.message

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 跟随态机（正向布局，overhang 判据）：越带脱离、回带复跟、带间滞回不翻转、不满一屏恒跟随、显式回底强制复跟。
class FollowStateTest {

    private fun state() = FollowState(detachBandPx = 72f, attachBandPx = 36f)

    @Test
    fun startsFollowing() {
        assertTrue(state().isFollowing)
    }

    @Test
    fun overhangBeyondDetachBandDetaches() {
        val s = state()
        s.onOverhang(200f)
        assertEquals(FollowMode.Detached, s.mode)
        assertFalse(s.isFollowing)
    }

    @Test
    fun returnsIntoAttachBandFollows() {
        val s = state()
        s.onOverhang(200f)
        s.onOverhang(36f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun hysteresisKeepsModeBetweenBands() {
        val s = state()
        s.onOverhang(200f)
        s.onOverhang(50f)
        assertEquals(FollowMode.Detached, s.mode)
        s.onOverhang(0f)
        s.onOverhang(50f)
        assertEquals(FollowMode.Following, s.mode)
    }

    @Test
    fun shortContentIsFollowing() {
        val s = state()
        s.onOverhang(-300f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun atAnchorLineIsFollowing() {
        val s = state()
        s.onOverhang(0f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun explicitFollowWins() {
        val s = state()
        s.onOverhang(200f)
        s.follow()
        assertTrue(s.isFollowing)
    }

    @Test
    fun restoredHistoryStartsDetached() {
        val s = state()
        s.startDetached()
        assertEquals(FollowMode.Detached, s.mode)
        s.onOverhang(0f)
        assertTrue(s.isFollowing)
    }
}
