package com.mine.minechat.feature.chat.message

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 跟随态机：越带脱离 / 回带复跟 / 滞回不翻转 / 显式回底强制复跟。
class FollowStateTest {

    private fun state() = FollowState(detachBandPx = 72f, attachBandPx = 36f)

    @Test
    fun startsFollowing() {
        assertTrue(state().isFollowing)
    }

    @Test
    fun leavesBandDetaches() {
        val s = state()
        s.onGeometry(200f)
        assertEquals(FollowMode.Detached, s.mode)
        assertFalse(s.isFollowing)
    }

    @Test
    fun returnsIntoAttachBandFollows() {
        val s = state()
        s.onGeometry(200f)
        s.onGeometry(36f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun hysteresisKeepsModeBetweenBands() {
        val s = state()
        s.onGeometry(200f)
        s.onGeometry(50f)
        assertEquals(FollowMode.Detached, s.mode)
        s.onGeometry(0f)
        s.onGeometry(50f)
        assertEquals(FollowMode.Following, s.mode)
    }

    @Test
    fun shortContentStaysFollowing() {
        val s = state()
        s.onGeometry(-400f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun explicitFollowWins() {
        val s = state()
        s.onGeometry(200f)
        s.follow()
        assertTrue(s.isFollowing)
    }

    @Test
    fun restoredHistoryStartsDetached() {
        val s = state()
        s.startDetached()
        assertEquals(FollowMode.Detached, s.mode)
        s.onGeometry(0f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun pendingPinIsConsumedOnce() {
        val s = state()
        assertFalse(s.takePendingPin())
        s.markPinIssued()
        assertTrue(s.takePendingPin())
        assertFalse(s.takePendingPin())
    }
}