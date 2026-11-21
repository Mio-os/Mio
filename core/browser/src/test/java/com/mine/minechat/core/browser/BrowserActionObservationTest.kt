package com.mine.minechat.core.browser

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserActionObservationTest {
    private val departure = BrowserSnapshot("origin", "https://example.com/", "Example", emptyList(), 0)
    private val redirect = departure.copy(documentId = "bounce", url = "https://redirect.test/")
    private val destination = departure.copy(documentId = "landing", url = "https://www.iana.org/domains/example")

    private fun page(snapshot: BrowserSnapshot?, version: Long = 0, finished: String? = null): BrowserActionPage {
        val panel = BrowserPanelState("chat", null, snapshot?.url.orEmpty(), snapshot)
        return BrowserActionPage(panel, version, finished)
    }

    private suspend fun TestScope.observe(expected: Boolean = false, timeline: (Long) -> BrowserActionPage) =
        observeBrowserAction(departure, 0, dispatched = true, click = true, expectsNavigation = expected,
            sample = { timeline(testScheduler.currentTime) }, readText = { null }, now = { testScheduler.currentTime })

    @Test
    fun `a link can repaint its source well before loading redirects to its final URL`() = runTest {
        val result = observe(expected = true) { elapsed ->
            when {
                elapsed < 850 -> page(departure.copy(revision = 3))
                elapsed < 1_100 -> page(null, 1)
                elapsed < 1_250 -> page(redirect, 1, redirect.url)
                elapsed < 1_600 -> page(null, 2)
                elapsed < 2_100 -> page(destination, 2, redirect.url)
                else -> page(destination, 2, destination.url)
            }
        }
        assertEquals("navigation_observed", result.status)
        assertEquals(destination, result.snapshot)
        assertTrue(testScheduler.currentTime >= 2_100)
    }

    @Test
    fun `a script button that briefly changes the DOM then navigates reports its destination`() = runTest {
        val result = observe { elapsed ->
            if (elapsed < 400) page(departure.copy(revision = 4)) else page(destination, 1, destination.url)
        }
        assertEquals("navigation_observed", result.status)
        assertEquals(destination.url, result.snapshot?.url)
    }

    @Test
    fun `a second request prevents the finished redirect page winning while page started is delayed`() = runTest {
        val progress = BrowserNavigationProgress()
        var secondRequest = false
        var landed = false
        progress.started()
        progress.committed(redirect.url)
        progress.finished(redirect.url, redirect.url)
        val result = observe { elapsed ->
            if (elapsed >= 100 && !secondRequest) {
                progress.requested(redirect.documentId, redirect.url)
                secondRequest = true
            }
            if (elapsed >= 1_200 && !landed) {
                progress.started()
                progress.committed(destination.url)
                progress.finished(destination.url, destination.url)
                landed = true
            }
            progress.sample(page(if (landed) destination else redirect).panel, 0)
        }
        assertEquals(destination, result.snapshot)
    }

    @Test
    fun `a finished native document keeps its final same-document address`() {
        val progress = BrowserNavigationProgress()
        progress.started()
        progress.committed(redirect.url)
        progress.committed(destination.url)
        progress.finished(redirect.url, destination.url)
        assertEquals(destination.url, progress.sample(page(destination).panel, 0).finishedUrl)
        progress.requested(null, destination.url)
        assertEquals(destination.url, progress.sample(page(destination).panel, 0).departingUrl)
        progress.started()
        assertNull(progress.sample(page(null).panel, 0).departingUrl)
    }

    @Test
    fun `SPA history settles without a page finished callback`() = runTest {
        val result = observe { elapsed -> if (elapsed < 140) page(redirect) else page(destination) }
        assertEquals("navigation_observed", result.status)
        assertEquals(destination.url, result.snapshot?.url)
    }

    @Test
    fun `an unfinished destination does not publish an intermediate URL as final`() = runTest {
        val result = observe(expected = true) { page(redirect, 1) }
        assertEquals("page_loading", result.status)
        assertNull(result.snapshot)
        assertNull(result.url)
    }

    @Test
    fun `an intended link with no navigation evidence does not return the source as its landing`() = runTest {
        val result = observe(expected = true) { page(departure.copy(revision = 9)) }
        assertEquals("result_unconfirmed", result.status)
        assertNull(result.snapshot)
        assertNull(result.url)
    }

    @Test
    fun `ordinary page edits need only the short observation window`() = runTest {
        val result = observe { page(departure.copy(revision = 2)) }
        assertEquals("page_changed", result.status)
        assertTrue(testScheduler.currentTime < 1_000)
    }

    @Test
    fun `a measured scroll at the page boundary returns without another observation delay`() = runTest {
        val result = observeBrowserAction(departure, 0, dispatched = true, click = false, expectsNavigation = false,
            sample = { page(departure) }, readText = { null }, now = { testScheduler.currentTime }, measuredScroll = true)
        assertEquals("dispatched", result.status)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun `requested text belongs to the settled page`() {
        val navigation = BrowserResult("navigation_observed", destination)
        val oldMatch = BrowserResult("expected_text_observed", departure, "old heading")
        val newMatch = BrowserResult("expected_text_observed", destination, "new heading")
        assertEquals("result_unconfirmed", navigation.withClickText(oldMatch).status)
        assertEquals(destination, navigation.withClickText(oldMatch).snapshot)
        assertEquals("expected_text_observed", navigation.withClickText(newMatch).status)
        assertEquals("new heading", navigation.withClickText(newMatch).text)
    }
}
