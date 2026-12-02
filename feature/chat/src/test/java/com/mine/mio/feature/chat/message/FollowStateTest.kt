package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 跟随意图：布局增长不脱跟；真实滑离/手动展开越带才脱离；显式读位不被布局恢复。
class FollowStateTest {

    private fun state() = FollowState(detachBandPx = 72f, attachBandPx = 36f)

    @Test fun restoredReaderNeedsAnExplicitReturnToTheTail() {
        val s = state()
        s.restoreRead(true)
        assertTrue(s.resolveReturn(500f))
        s.onLayout(0f)
        assertFalse(s.isFollowing)
        s.follow() // The existing jump-to-bottom and send actions.
        assertTrue(s.isFollowing)
        s.holdRead()
        s.onUserScroll(20f, away = false)
        assertTrue(s.isFollowing)
    }

    @Test fun unchangedFollowerResumesAndDetachedHistoryKeepsItsIntent() {
        val s = state()
        s.restoreRead(true)
        assertTrue(s.resolveReturn(55f))
        assertTrue(s.isFollowing)
        s.restoreRead(false)
        assertFalse(s.resolveReturn(0f))
        s.onLayout(0f)
        assertFalse(s.isFollowing)
    }

    @Test
    fun startsFollowing() {
        assertTrue(state().isFollowing)
    }

    @Test
    fun userScrollBeyondDetachBandDetaches() {
        val s = state()
        s.onUserScroll(200f, away = true)
        assertEquals(FollowMode.Detached, s.mode)
        assertFalse(s.isFollowing)
    }

    @Test
    fun automaticGrowthIncludingAnOffscreenTailNeverDetachesFollowing() {
        val s = state()
        for (overhang in listOf(50f, 200f, 20_000f, Float.POSITIVE_INFINITY)) {
            s.onLayout(overhang)
            assertTrue("Layout growth must retain the intent at overhang=$overhang", s.isFollowing)
        }
    }

    @Test
    fun manualExpansionDetachesOnlyBeyondTheBand() {
        val s = state()
        s.onExpansion(72f)
        assertTrue(s.isFollowing)
        s.onExpansion(200f)
        assertFalse(s.isFollowing)
    }

    @Test
    fun heldReadSurvivesGrowthAndCollapseUntilTheUserReturns() {
        val s = state()
        s.holdRead("selection")
        for (overhang in listOf(Float.POSITIVE_INFINITY, 200f, 0f, -300f)) {
            s.onLayout(overhang)
            assertFalse("Layout must not release explicit reading at overhang=$overhang", s.isFollowing)
        }
        s.onUserScroll(50f, away = false)
        assertFalse(s.isFollowing)
        s.onUserScroll(36f, away = false)
        assertTrue(s.isFollowing)
    }

    @Test
    fun returnsIntoAttachBandFollows() {
        val s = state()
        s.onUserScroll(200f, away = true)
        s.onUserScroll(36f, away = false)
        assertTrue(s.isFollowing)
    }

    @Test
    fun hysteresisKeepsModeBetweenBands() {
        val s = state()
        s.onUserScroll(200f, away = true)
        s.onUserScroll(50f, away = false)
        assertEquals(FollowMode.Detached, s.mode)
        s.onUserScroll(0f, away = false)
        s.onUserScroll(50f, away = true)
        assertEquals(FollowMode.Following, s.mode)
    }

    @Test
    fun shortContentIsFollowing() {
        val s = state()
        s.onLayout(-300f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun atAnchorLineIsFollowing() {
        val s = state()
        s.onLayout(0f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun explicitFollowWins() {
        val s = state()
        s.onExpansion(200f)
        s.follow()
        assertTrue(s.isFollowing)
    }

    @Test
    fun restoredHistoryStartsDetached() {
        val s = state()
        s.startDetached()
        assertEquals(FollowMode.Detached, s.mode)
        s.onLayout(0f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun collapsingContentBackWithinAttachBandRestoresFollowingWithoutUserScroll() {
        val s = state()
        // 模拟展开长思考把底边推出脱离带，再收起回到不足一屏（非手势滚动）
        s.onExpansion(600f)
        assertFalse(s.isFollowing)
        // 收起中途 overhang 仍大于 0.5px（即使已落入 12dp 手势复跟带）绝不能提前复跟触发向下补滚
        s.onLayout(30f)
        assertFalse(s.isFollowing)
        s.onLayout(10f)
        assertFalse(s.isFollowing)
        s.onLayout(-200f)
        assertTrue(s.isFollowing)
    }

    @Test
    fun collapseAfterExpansionRestoresFollowingEvenWhenContentOverflows() {
        val s = state()
        s.onExpansion(600f)
        assertEquals(FollowStatus.PausedByExpansion, s.status)
        assertFalse(s.isFollowing)
        // 下方已有流式正文超出视口（onLayout 无法触发 <= 0.5f），折叠完成后仍应恢复跟随
        s.onLayout(300f)
        assertFalse(s.isFollowing)
        s.onCollapse()
        assertTrue(s.isFollowing)
    }

    @Test
    fun userScrollAwayDuringExpansionUpgradesToDetachedSoCollapseDoesNotHijackRead() {
        val s = state()
        s.onExpansion(600f)
        assertEquals(FollowStatus.PausedByExpansion, s.status)
        s.onUserScroll(500f, away = true)
        assertEquals(FollowStatus.Detached(explicit = false), s.status)
        s.onCollapse()
        assertFalse(s.isFollowing)
    }

    @Test
    fun historicalItemAtAnchorCannotRestoreFollowingOrSaveAsBottom() {
        val layout = layoutWithLastVisibleItem(index = 12, total = 50)
        val s = state().apply { startDetached() }

        s.onLayout(checkNotNull(layout.lastItemOverhangPx(40f)))

        assertFalse(s.isFollowing)
        assertFalse(layout.isAtBottom(40f))
    }

    @Test
    fun trueLastItemAtAnchorCanRestoreFollowingAndSaveAsBottom() {
        val layout = layoutWithLastVisibleItem(index = 49, total = 50)
        val s = state().apply { startDetached() }

        s.onLayout(checkNotNull(layout.lastItemOverhangPx(40f)))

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
