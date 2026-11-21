package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 跟随态机（正向布局，overhang 判据）：越带脱离、回带复跟、带间滞回不翻转、不满一屏恒跟随、显式回底强制复跟。
class FollowStateTest {

    private fun state() = FollowState(detachBandPx = 72f, attachBandPx = 36f)

    @Test fun restoredReaderNeedsAnExplicitReturnToTheTail() {
        val s = state()
        s.restoreRead(true)
        assertTrue(s.resolveReturn(500f))
        s.onOverhang(0f)
        assertFalse(s.isFollowing)
        s.follow() // The existing jump-to-bottom and send actions.
        assertTrue(s.isFollowing)
        s.holdRead()
        s.onOverhang(20f, fromUserScroll = true)
        assertTrue(s.isFollowing)
    }

    @Test fun unchangedFollowerResumesAndDetachedHistoryKeepsItsIntent() {
        val s = state()
        s.restoreRead(true)
        assertTrue(s.resolveReturn(55f))
        assertTrue(s.isFollowing)
        s.restoreRead(false)
        assertFalse(s.resolveReturn(0f))
        s.onOverhang(0f)
        assertFalse(s.isFollowing)
    }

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

    @Test
    fun shortExpansionUsesFreeSpaceAndKeepsFollowingAtTheBoundary() {
        val s = state()
        val expansion = checkNotNull(s.beginExpansion(overhangPx = -48f, currentHeightPx = 0))
        assertTrue(s.isExpanding)

        expansion.measure(open = true, fullHeightPx = 120, heightPx = 0)
        assertTrue(s.isFollowing)
        assertTrue(s.isExpanding)

        expansion.measure(open = true, fullHeightPx = 120, heightPx = 120)
        assertTrue(s.isFollowing)
        assertFalse(s.isExpanding)
    }

    @Test
    fun longExpansionDetachesBeforeGrowthAndRequiresIntentToReattach() {
        val s = state()
        val expansion = checkNotNull(s.beginExpansion(overhangPx = -48f, currentHeightPx = 0))

        expansion.measure(open = true, fullHeightPx = 121, heightPx = 0)
        assertFalse(s.isFollowing)
        expansion.measure(open = true, fullHeightPx = 121, heightPx = 121)
        assertFalse(s.isExpanding)

        s.onOverhang(0f)
        s.onOverhang(37f, fromUserScroll = true)
        assertFalse(s.isFollowing)
        s.onOverhang(36f, fromUserScroll = true)
        assertTrue(s.isFollowing)
    }

    @Test
    fun overlappingOpeningsUseTheirCombinedHeight() {
        val s = state()
        val first = checkNotNull(s.beginExpansion(overhangPx = -100f, currentHeightPx = 0))
        first.measure(open = true, fullHeightPx = 100, heightPx = 80)
        val second = checkNotNull(s.beginExpansion(overhangPx = -20f, currentHeightPx = 0))
        second.measure(open = true, fullHeightPx = 80, heightPx = 0)

        assertFalse(s.isFollowing)
        first.finish(100)
        assertTrue(s.isExpanding)
        second.finish(80)
        assertFalse(s.isExpanding)
    }

    @Test
    fun reversingOrDisposingAnOpeningReleasesItsHold() {
        val s = state()
        val expansion = checkNotNull(s.beginExpansion(overhangPx = 0f, currentHeightPx = 0))
        expansion.measure(open = true, fullHeightPx = 60, heightPx = 30)

        expansion.measure(open = false, fullHeightPx = 60, heightPx = 0)

        assertTrue(s.isFollowing)
        assertFalse(s.isExpanding)
    }

    @Test
    fun explicitReturnToBottomOverridesAnOpening() {
        val s = state()
        val expansion = checkNotNull(s.beginExpansion(overhangPx = 0f, currentHeightPx = 0))
        expansion.measure(open = true, fullHeightPx = 200, heightPx = 0)

        s.follow()
        expansion.measure(open = true, fullHeightPx = 200, heightPx = 120)

        assertTrue(s.isFollowing)
        assertFalse(s.isExpanding)
    }

    @Test
    fun historicalItemAtAnchorCannotRestoreFollowingOrSaveAsBottom() {
        val layout = layoutWithLastVisibleItem(index = 12, total = 50)
        val s = state().apply { startDetached() }

        s.onOverhang(checkNotNull(layout.lastItemOverhangPx(40f)))

        assertFalse(s.isFollowing)
        assertFalse(layout.isAtBottom(40f))
    }

    @Test
    fun trueLastItemAtAnchorCanRestoreFollowingAndSaveAsBottom() {
        val layout = layoutWithLastVisibleItem(index = 49, total = 50)
        val s = state().apply { startDetached() }

        s.onOverhang(checkNotNull(layout.lastItemOverhangPx(40f)))

        assertTrue(s.isFollowing)
        assertTrue(layout.isAtBottom(40f))
    }

    private fun layoutWithLastVisibleItem(index: Int, total: Int): LazyListLayoutInfo =
        object : LazyListLayoutInfo {
            override val visibleItemsInfo = listOf(
                object : LazyListItemInfo {
                    override val index = index
                    override val key = "message-$index"
                    override val offset = 780
                    override val size = 180
                    override val contentType: Any? = null
                },
            )
            override val totalItemsCount = total
            override val viewportStartOffset = 0
            override val viewportEndOffset = 1000
        }
}
