package com.mine.mio.feature.chat.message

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopStageAnchorTest {

    private data class FakeItem(
        override val index: Int,
        override val offset: Int,
        override val size: Int,
        override val key: Any = "k$index",
    ) : LazyListItemInfo

    private fun fakeLayout(
        viewportHeight: Int,
        items: List<LazyListItemInfo>,
        totalCount: Int = items.size,
        beforePadding: Int = 0,
    ): LazyListLayoutInfo = object : LazyListLayoutInfo {
        override val visibleItemsInfo: List<LazyListItemInfo> = items
        override val viewportStartOffset: Int = -beforePadding
        override val viewportEndOffset: Int = viewportHeight - beforePadding
        override val totalItemsCount: Int = totalCount
        override val viewportSize: IntSize = IntSize(400, viewportHeight)
        override val orientation: Orientation = Orientation.Vertical
        override val reverseLayout: Boolean = false
        override val beforeContentPadding: Int = beforePadding
        override val afterContentPadding: Int = 0
        override val mainAxisItemSpacing: Int = 0
    }

    @Test
    fun `stage slack shrinks 1-to-1 as reply grows and hands off cleanly at viewport bottom`() {
        val anchor = TopStageAnchor()
        val baseBottom = 200f
        // 可视舞台净高 V = 1000 - 200 = 800
        anchor.beginPin("u10", 800f)
        assertTrue(anchor.holdingAnchor)
        assertEquals(800f, anchor.slackPx, 0.01f)

        // 发送后用户消息停在 offset=0（高 80），回复尚未开始
        val handedOff1 = anchor.onLayout(
            layout = fakeLayout(1000, listOf(FakeItem(10, offset = 0, size = 80)), totalCount = 11),
            baseBottomPaddingPx = baseBottom,
            anchorRowIndex = 10,
            peekMaxPx = 240,
        )
        assertFalse(handedOff1)
        assertTrue(anchor.holdingAnchor)
        assertEquals(720f, anchor.slackPx, 0.01f)

        // 回复长到 400px（总占舞台 480px），余量同步收减到 320px
        val handedOff2 = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(10, offset = 0, size = 80), FakeItem(11, offset = 80, size = 400)),
                totalCount = 12,
            ),
            baseBottomPaddingPx = baseBottom,
            anchorRowIndex = 10,
            peekMaxPx = 240,
        )
        assertFalse(handedOff2)
        assertTrue(anchor.holdingAnchor)
        assertEquals(320f, anchor.slackPx, 0.01f)

        // 回复长到 740px（总占舞台 820px > V=800）：余量归零并交棒
        val handedOff3 = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(10, offset = 0, size = 80), FakeItem(11, offset = 80, size = 740)),
                totalCount = 12,
            ),
            baseBottomPaddingPx = baseBottom,
            anchorRowIndex = 10,
            peekMaxPx = 240,
        )
        assertTrue(handedOff3)
        assertFalse(anchor.holdingAnchor)
        assertEquals(0f, anchor.slackPx, 0.01f)
        assertNull(anchor.messageId)
    }

    @Test
    fun `tall user message clamps visible peek height and preserves full stage below`() {
        val anchor = TopStageAnchor()
        val baseBottom = 200f
        anchor.beginPin("u5", 800f)
        // 用户消息高 500，最大露出 200 ⇒ offset = -300，可见顶边 = 0，底边 = 200
        val handedOff = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(5, offset = -300, size = 500), FakeItem(6, offset = 200, size = 100)),
                totalCount = 7,
            ),
            baseBottomPaddingPx = baseBottom,
            anchorRowIndex = 5,
            peekMaxPx = 200,
        )
        assertFalse(handedOff)
        assertEquals(300, anchor.anchorOffsetPx)
        // stageTop = -300 + 300 = 0；lastBottom = 300 ⇒ neededSlack = 800 - 300 = 500
        assertEquals(500f, anchor.slackPx, 0.01f)
    }

    @Test
    fun `user scroll releases anchor without jumping and drops slack once tail passes anchor line`() {
        val anchor = TopStageAnchor()
        val baseBottom = 200f
        anchor.beginPin("u3", 800f)
        val initialLayout = fakeLayout(
            1000,
            listOf(FakeItem(3, offset = 0, size = 80), FakeItem(4, offset = 80, size = 120)),
            totalCount = 5,
        )
        anchor.onLayout(initialLayout, baseBottom, anchorRowIndex = 3, peekMaxPx = 240)
        assertEquals(600f, anchor.slackPx, 0.01f)

        // 用户轻向上划动，末项底边仍在锚线上方（300 < 800）→ 立即放弃持有但不骤清余量防画面跳动
        val midScrollLayout = fakeLayout(
            1000,
            listOf(FakeItem(3, offset = 100, size = 80), FakeItem(4, offset = 180, size = 120)),
            totalCount = 5,
        )
        anchor.onUserScroll(midScrollLayout, baseBottom)
        assertFalse(anchor.holdingAnchor)
        assertEquals(600f, anchor.slackPx, 0.01f)

        // 用户继续上翻直到末项底边落到锚线以下（820 >= 800）→ 无感清零
        val farScrollLayout = fakeLayout(
            1000,
            listOf(FakeItem(2, offset = 0, size = 620), FakeItem(3, offset = 620, size = 80), FakeItem(4, offset = 700, size = 120)),
            totalCount = 5,
        )
        anchor.onLayout(farScrollLayout, baseBottom, anchorRowIndex = 3, peekMaxPx = 240)
        assertEquals(0f, anchor.slackPx, 0.01f)
        assertFalse(anchor.isActive)
    }

    @Test
    fun `scroll controller 2x2 matrix gates canFollow accurately`() {
        val follow = FollowState(detachBandPx = 48f, attachBandPx = 24f)
        val controller = MessageScrollController(LazyListState(), follow, ListTouchFlag())

        // 1. autoScroll=true, pin=false（默认）：直接允许自动跟随
        controller.autoScrollEnabled = true
        controller.pinUserMessageEnabled = false
        assertTrue(controller.canFollow)

        // 2. autoScroll=true, pin=true：置顶期暂不追底，交棒清场后自动恢复跟随
        controller.pinUserMessageEnabled = true
        controller.topStage.beginPin("u1", 800f)
        assertFalse(controller.canFollow)
        controller.topStage.clear()
        assertTrue(controller.canFollow)

        // 3. autoScroll=false, pin=true：交棒清场后依然不跟随
        controller.autoScrollEnabled = false
        controller.topStage.beginPin("u2", 800f)
        assertFalse(controller.canFollow)
        controller.topStage.clear()
        assertFalse(controller.canFollow)

        // 4. autoScroll=false, pin=false：永远不跟随
        controller.pinUserMessageEnabled = false
        assertFalse(controller.canFollow)
    }
}
