package com.mine.mio.feature.chat.message.parts

import com.mine.mio.feature.chat.message.CollapseHandle
import com.mine.mio.feature.chat.message.ExpansionHandle
import com.mine.mio.feature.chat.message.ListAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualExpansionTest {
    @Test
    fun measurementDoesNotPublishIntentAndPlaceholderCannotCompleteTheClick() {
        val fixture = Fixture()
        fixture.expansion.toggle(expanding = true)
        val complete = fixture.expansion.readiness!!.register(ready = false)!!
        fixture.expansion.measured(fullHeight = 30, shownHeight = 30, settled = true)
        assertTrue(fixture.requests.single().deltas.isEmpty())
        fixture.expansion.consumeMeasurement()
        assertTrue(fixture.requests.single().deltas.isEmpty())
        assertEquals(1, fixture.requests.single().pendingReports)
        assertEquals(0, fixture.requests.single().finishes)

        complete()
        fixture.expansion.consumeMeasurement()
        assertTrue("Completion must wait for the completed content's geometry", fixture.requests.single().deltas.isEmpty())
        fixture.expansion.measured(fullHeight = 900, shownHeight = 900, settled = true)
        assertTrue("Even the completed measure cannot write follow state", fixture.requests.single().deltas.isEmpty())
        fixture.expansion.consumeMeasurement()
        assertEquals(listOf(900f), fixture.requests.single().deltas)
        assertEquals(1, fixture.requests.single().finishes)
    }

    @Test
    fun laterContentCannotEnrollInAnAlreadyMeasuredExpansion() {
        val fixture = Fixture()
        fixture.expansion.toggle(expanding = true)
        val readiness = fixture.expansion.readiness!!
        fixture.expansion.measured(fullHeight = 30, shownHeight = 0, settled = false)
        assertEquals(null, readiness.register(ready = false))
        assertTrue(readiness.ready)
    }

    @Test
    fun firstRevealMeasureReportsTheWholeExpansionBeforeItIsShown() {
        val fixture = Fixture()
        fixture.expansion.toggle(expanding = true)

        fixture.expansion.measured(fullHeight = 900, shownHeight = 0, settled = false)
        fixture.expansion.consumeMeasurement()
        assertEquals(listOf(900f), fixture.requests.single().deltas)
        assertEquals(0, fixture.requests.single().finishes)

        fixture.expansion.measured(fullHeight = 920, shownHeight = 460, settled = false)
        fixture.expansion.consumeMeasurement()
        fixture.expansion.measured(fullHeight = 920, shownHeight = 920, settled = true)
        fixture.expansion.consumeMeasurement()
        assertEquals(listOf(900f), fixture.requests.single().deltas)
        assertEquals(1, fixture.requests.single().finishes)
    }

    @Test
    fun reversingAndReopeningUsesTheCurrentlyVisibleHeight() {
        val fixture = Fixture()
        fixture.expansion.toggle(expanding = true)
        fixture.expansion.measured(fullHeight = 900, shownHeight = 400, settled = false)
        fixture.expansion.consumeMeasurement()
        fixture.expansion.toggle(expanding = false)
        fixture.expansion.measured(fullHeight = 900, shownHeight = 250, settled = false)
        fixture.expansion.consumeMeasurement()
        fixture.expansion.toggle(expanding = true)
        fixture.expansion.measured(fullHeight = 950, shownHeight = 250, settled = false)
        fixture.expansion.consumeMeasurement()
        fixture.expansion.measured(fullHeight = 950, shownHeight = 950, settled = true)
        fixture.expansion.consumeMeasurement()

        assertEquals(1, fixture.requests[0].cancels)
        assertEquals(0, fixture.requests[0].finishes)
        assertEquals(listOf(700f), fixture.requests[1].deltas)
        assertEquals(1, fixture.requests[1].finishes)
    }

    @Test
    fun restoredExpansionDoesNotClaimAUserGesture() {
        val fixture = Fixture()
        fixture.expansion.measured(fullHeight = 900, shownHeight = 900, settled = true)
        fixture.expansion.consumeMeasurement()
        assertTrue(fixture.requests.isEmpty())
    }

    @Test
    fun laterToolGrowthDoesNotReopenOrRefinishTheExpansion() {
        val fixture = Fixture()
        fixture.expansion.toggle(expanding = true)
        fixture.expansion.measured(fullHeight = 30, shownHeight = 30, settled = true)
        fixture.expansion.consumeMeasurement()
        fixture.expansion.measured(fullHeight = 3000, shownHeight = 3000, settled = true)
        fixture.expansion.consumeMeasurement()
        fixture.expansion.cancel()

        assertEquals(1, fixture.requests.size)
        assertEquals(listOf(30f), fixture.requests.single().deltas)
        assertEquals(1, fixture.requests.single().finishes)
        assertEquals(0, fixture.requests.single().cancels)
    }

    @Test
    fun releasedClosedContentStartsTheNextExpansionAtZero() {
        val fixture = Fixture()
        fixture.expansion.measured(fullHeight = 900, shownHeight = 1, settled = false)
        fixture.expansion.consumeMeasurement()
        fixture.expansion.hidden()
        fixture.expansion.toggle(expanding = true)
        fixture.expansion.measured(fullHeight = 900, shownHeight = 0, settled = false)
        fixture.expansion.consumeMeasurement()
        fixture.expansion.cancel()
        fixture.expansion.cancel()

        assertEquals(listOf(900f), fixture.requests.single().deltas)
        assertEquals(1, fixture.requests.single().cancels)
        assertEquals(0, fixture.requests.single().finishes)
    }

    @Test
    fun collapseTracksHandleUntilHiddenAndCancelsOnReexpand() {
        val fixture = Fixture()
        fixture.expansion.toggle(expanding = true)
        fixture.expansion.measured(fullHeight = 900, shownHeight = 900, settled = true)
        fixture.expansion.consumeMeasurement()

        fixture.expansion.toggle(expanding = false)
        assertEquals(1, fixture.collapses.size)
        assertEquals(0, fixture.collapses.single().finishes)
        // 折叠动画中途 cancel()（ContentReveal SideEffect）不能取消折叠事务
        fixture.expansion.cancel()
        assertEquals(0, fixture.collapses.single().cancels)
        fixture.expansion.hidden()
        assertEquals(1, fixture.collapses.single().finishes)

        // 再次展开并中途反向展开：取消前一个折叠句柄而不触发 finish
        fixture.expansion.toggle(expanding = true)
        fixture.expansion.measured(fullHeight = 900, shownHeight = 400, settled = false)
        fixture.expansion.consumeMeasurement()
        fixture.expansion.toggle(expanding = false)
        fixture.expansion.toggle(expanding = true)
        assertEquals(2, fixture.collapses.size)
        assertEquals(0, fixture.collapses[1].finishes)
        assertEquals(1, fixture.collapses[1].cancels)
    }

    private class Fixture {
        val requests = mutableListOf<Request>()
        val collapses = mutableListOf<Collapse>()
        val expansion = ManualExpansion(ListAnchor(
            onExpansionStart = { Request().also { requests += it } },
            onCollapseStart = { Collapse().also { collapses += it } },
        ))
    }

    private class Collapse : CollapseHandle {
        var finishes = 0
        var cancels = 0
        override fun finish() { finishes++ }
        override fun cancel() { cancels++ }
    }

    private class Request : ExpansionHandle {
        val deltas = mutableListOf<Float>()
        var finishes = 0
        var cancels = 0
        var pendingReports = 0

        override fun onPendingContent() { pendingReports++ }
        override fun onMeasured(deltaPx: Float) { deltas += deltaPx }
        override fun finish() { finishes++ }
        override fun cancel() { cancels++ }
    }
}
