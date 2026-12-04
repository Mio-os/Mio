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
        afterPadding: Int = 0,
    ): LazyListLayoutInfo = object : LazyListLayoutInfo {
        override val visibleItemsInfo: List<LazyListItemInfo> = items
        override val viewportStartOffset: Int = -beforePadding
        override val viewportEndOffset: Int = viewportHeight - beforePadding
        override val totalItemsCount: Int = totalCount
        override val viewportSize: IntSize = IntSize(400, viewportHeight)
        override val orientation: Orientation = Orientation.Vertical
        override val reverseLayout: Boolean = false
        override val beforeContentPadding: Int = beforePadding
        override val afterContentPadding: Int = afterPadding
        override val mainAxisItemSpacing: Int = 0
    }

    @Test
    fun `lastRowMinHeight stays constant while reply grows and survives overflow without self-destructing`() {
        val anchor = TopStageAnchor()
        val baseBottom = 200f
        // 容器高 1000，顶留白 100，底留白 200 ⇒ 净可视舞台高 V = 900 - 200 = 700
        anchor.beginPin("u10", 700)
        anchor.finishProgrammaticScroll("u10", userReleased = false)
        assertTrue(anchor.pinned)
        assertEquals(700, anchor.lastRowMinHeightPx)

        // 用户消息高 80，回复初始 40（被 minHeight 撑到 620）⇒ otherHeight = 80, minHeight = 700 - 80 = 620
        anchor.lastRowNaturalHeightPx = 40
        val recenter1 = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(10, offset = 0, size = 80), FakeItem(11, offset = 80, size = 620)),
                totalCount = 12,
                beforePadding = 100,
                afterPadding = 200,
            ),
            baseBottomPaddingPx = baseBottom,
            anchorRowIndex = 10,
            peekMaxPx = 240,
        )
        assertNull(recenter1)
        assertTrue(anchor.pinned)
        assertEquals(620, anchor.lastRowMinHeightPx)

        // 回复自然长到 400（仍 < 620）：minHeight 纹丝不动，仍停在 620
        anchor.lastRowNaturalHeightPx = 400
        val recenter2 = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(10, offset = 0, size = 80), FakeItem(11, offset = 80, size = 620)),
                totalCount = 12,
                beforePadding = 100,
                afterPadding = 200,
            ),
            baseBottomPaddingPx = baseBottom,
            anchorRowIndex = 10,
            peekMaxPx = 240,
        )
        assertNull(recenter2)
        assertTrue(anchor.pinned)
        assertEquals(620, anchor.lastRowMinHeightPx)

        // 回复或思考展开到 900（> 620，overhang = +280）：释放 pinned 交棒给跟随，但保留 lastRowMinHeightPx = 620 防折叠塌底
        anchor.lastRowNaturalHeightPx = 900
        val recenter3 = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(10, offset = 0, size = 80), FakeItem(11, offset = 80, size = 900)),
                totalCount = 12,
                beforePadding = 100,
                afterPadding = 200,
            ),
            baseBottomPaddingPx = baseBottom,
            anchorRowIndex = 10,
            peekMaxPx = 240,
        )
        assertNull(recenter3)
        assertFalse(anchor.pinned)
        assertEquals("溢出后必须保留 minHeight，避免折叠回缩时塌到底部", 620, anchor.lastRowMinHeightPx)
        assertEquals("u10", anchor.messageId)
    }

    @Test
    fun `tall user message clamps visible peek height and preserves full stage below`() {
        val anchor = TopStageAnchor()
        val baseBottom = 200f
        anchor.beginPin("u5", 800)
        anchor.updateAnchorNaturalHeight(500)
        anchor.finishProgrammaticScroll("u5", userReleased = false)
        // 用户消息高 500，最大露出 200 ⇒ desiredOffset = 300，neededHeight = 800 + 300 = 1100
        // otherHeight = lastItem.offset - anchorItem.offset = 200 - (-300) = 500 ⇒ minHeight = 1100 - 500 = 600
        anchor.lastRowNaturalHeightPx = 100
        val recenter = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(5, offset = -300, size = 500), FakeItem(6, offset = 200, size = 600)),
                totalCount = 7,
                afterPadding = 200,
            ),
            baseBottomPaddingPx = baseBottom,
            anchorRowIndex = 5,
            peekMaxPx = 200,
        )
        assertNull(recenter)
        assertEquals(300, anchor.anchorOffsetPx)
        assertEquals(600, anchor.lastRowMinHeightPx)
    }

    @Test
    fun `keyboard close pushing anchor down triggers recenter back to exact top line`() {
        val anchor = TopStageAnchor()
        // 初始键盘弹出：bottom = 500, V = 1000 - 500 = 500, other = 80 ⇒ minHeight = 420
        anchor.beginPin("u3", 500)
        anchor.finishProgrammaticScroll("u3", userReleased = false)
        anchor.lastRowNaturalHeightPx = 100
        anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(3, offset = 0, size = 80), FakeItem(4, offset = 80, size = 420)),
                totalCount = 5,
                afterPadding = 500,
            ),
            baseBottomPaddingPx = 500f,
            anchorRowIndex = 3,
            peekMaxPx = 240,
        )
        assertEquals(420, anchor.lastRowMinHeightPx)

        // 键盘收起：syncBottomPadding 在同帧布局前即把 minHeight 同步扩大到 720，-Δ 与 +Δ 抵消不产生回弹
        anchor.syncBottomPadding(200f)
        assertEquals("键盘收起同帧 syncBottomPadding 应立刻扩大 minHeight 到 720", 720, anchor.lastRowMinHeightPx)

        // 若因异常外部扰动导致锚点偏离顶线，onLayout 仍兜底返回精确顶线 offset=0 校正
        val recenter = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(3, offset = 300, size = 80), FakeItem(4, offset = 380, size = 720)),
                totalCount = 5,
                afterPadding = 200,
            ),
            baseBottomPaddingPx = 200f,
            anchorRowIndex = 3,
            peekMaxPx = 240,
        )
        assertEquals("被挤偏的锚点应立即返回精确顶线 offset=0 校正", 0, recenter)
        assertTrue(anchor.pinned)
    }

    @Test
    fun `keyboard open shrinking minHeight does not falsely release pin on transient blank overhang`() {
        val anchor = TopStageAnchor()
        anchor.beginPin("u3", 800)
        anchor.finishProgrammaticScroll("u3", userReleased = false)
        anchor.lastRowNaturalHeightPx = 120
        anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(3, offset = 0, size = 80), FakeItem(4, offset = 80, size = 720)),
                totalCount = 5,
                afterPadding = 200,
            ),
            baseBottomPaddingPx = 200f,
            anchorRowIndex = 3,
            peekMaxPx = 240,
        )
        assertEquals(720, anchor.lastRowMinHeightPx)

        // 键盘弹出瞬间：bottom 升到 500（V=500），但末行本帧仍保留旧尺寸 720（真实内容仅 120 <= 新 minHeight 420）
        val recenter = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(3, offset = 0, size = 80), FakeItem(4, offset = 80, size = 720)),
                totalCount = 5,
                afterPadding = 500,
            ),
            baseBottomPaddingPx = 500f,
            anchorRowIndex = 3,
            peekMaxPx = 240,
        )
        assertNull(recenter)
        assertEquals(420, anchor.lastRowMinHeightPx)
        assertTrue("空白收缩的瞬态过冲绝不能误释放 pinned", anchor.pinned)
    }

    @Test
    fun `user scroll unpins recenter without dropping lastRowMinHeight`() {
        val anchor = TopStageAnchor()
        anchor.beginPin("u3", 800)
        anchor.finishProgrammaticScroll("u3", userReleased = false)
        anchor.lastRowNaturalHeightPx = 120
        anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(3, offset = 0, size = 80), FakeItem(4, offset = 80, size = 720)),
                totalCount = 5,
                afterPadding = 200,
            ),
            baseBottomPaddingPx = 200f,
            anchorRowIndex = 3,
            peekMaxPx = 240,
        )
        assertEquals(720, anchor.lastRowMinHeightPx)

        anchor.unpin()
        assertFalse(anchor.pinned)
        assertEquals("手动滑动后停止强按回顶，但保留 minHeight 防跳动与塌陷", 720, anchor.lastRowMinHeightPx)

        // 此时锚点偏移不会再触发自动回顶
        val recenter = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(3, offset = 180, size = 80), FakeItem(4, offset = 260, size = 720)),
                totalCount = 5,
                afterPadding = 200,
            ),
            baseBottomPaddingPx = 200f,
            anchorRowIndex = 3,
            peekMaxPx = 240,
        )
        assertNull(recenter)
    }

    @Test
    fun `scroll controller 2x2 matrix gates canFollow accurately`() {
        val follow = FollowState(detachBandPx = 48f, attachBandPx = 24f)
        val controller = MessageScrollController(LazyListState(), follow, ListTouchFlag())

        // 1. autoScroll=true, pin=false（默认）：直接允许自动跟随
        controller.autoScrollEnabled = true
        controller.pinUserMessageEnabled = false
        assertTrue(controller.canFollow)

        // 2. autoScroll=true, pin=true：置顶动画期间暂不追底，动画结束即可按溢出自然续跟
        controller.pinUserMessageEnabled = true
        controller.topStage.programmaticScrolling = true
        controller.topStage.beginPin("u1", 800)
        assertFalse(controller.canFollow)
        controller.topStage.finishProgrammaticScroll("u1", userReleased = false)
        assertTrue(controller.canFollow)

        // 3. autoScroll=false, pin=true：始终不自动追底
        controller.autoScrollEnabled = false
        assertFalse(controller.canFollow)

        // 4. autoScroll=false, pin=false：永远不跟随
        controller.pinUserMessageEnabled = false
        assertFalse(controller.canFollow)
    }

    @Test
    fun `regenerate swap keeps stage height invariant when old reply disappears and new reply enters`() {
        val anchor = TopStageAnchor()
        val baseBottom = 200f
        // 容器高 1000，顶留白 100，底留白 200 ⇒ 净可视舞台高 V = 700
        anchor.beginPin("u10", 700, viewportEndOffsetPx = 900)
        anchor.finishProgrammaticScroll("u10", userReleased = false)

        // 首轮回复 a11 入列（u10 高 80 + 间距 12 ⇒ otherHeight = 92，末行最小高 = 608）
        anchor.lastRowNaturalHeightPx = 60
        val recenter1 = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(10, offset = 0, size = 80), FakeItem(11, offset = 92, size = 608)),
                totalCount = 12,
                beforePadding = 100,
                afterPadding = 200,
            ),
            baseBottomPaddingPx = baseBottom,
            anchorRowIndex = 10,
            peekMaxPx = 240,
        )
        assertNull(recenter1)
        assertEquals(608, anchor.lastRowMinHeightPx)
        assertEquals(608, anchor.minHeightForLastRow("a11"))

        // 点击重试瞬间：旧回复 a11 消失，u10 临时成为末行 ⇒ 当帧尚未跑 onLayout 就必须立刻给满整屏 700，绝不缩回 608
        assertEquals("重试切走旧回复同帧，锚点末行应直接给满整屏舞台高度", 700, anchor.minHeightForLastRow("u10"))

        // 仅剩 u10 期间执行 onLayout：必须保留 cachedOtherHeightPx=92，不能清零
        anchor.lastRowNaturalHeightPx = 80
        val recenter2 = anchor.onLayout(
            layout = fakeLayout(
                1000,
                listOf(FakeItem(10, offset = 0, size = 700)),
                totalCount = 11,
                beforePadding = 100,
                afterPadding = 200,
            ),
            baseBottomPaddingPx = baseBottom,
            anchorRowIndex = 10,
            peekMaxPx = 240,
        )
        assertNull(recenter2)
        assertTrue(anchor.pinned)
        assertEquals(700, anchor.lastRowMinHeightPx)

        // 新回复 a12 首包入列瞬间：尚未跑 onLayout 即可用保留的 cachedOtherHeightPx=92 同帧精确算出 608
        assertEquals("新回复入列同帧应立刻扣除保留的 otherHeight", 608, anchor.minHeightForLastRow("a12"))
    }
}
