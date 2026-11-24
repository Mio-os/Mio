package com.mine.mio.core.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserPageNavigationTest {
    private val url = "https://example.com/form"
    private val old = BrowserSnapshot("old", url, "Form", emptyList(), 0)
    private val owner = BrowserPanelState("chat", null, url, old, BrowserStatus.Ready,
        picking = true, selection = BrowserSelection(old.reference(1), 1))

    @Test
    fun `reload rejects old numbers even at the same URL and waits for commit and a new snapshot`() {
        val invalidation = BrowserPageInvalidation()
        val loading = invalidation.invalidate(owner, navigation = true)
        assertNull(loading.snapshot)
        assertNull(loading.selection)
        assertFalse(loading.picking)
        assertFalse(invalidation.accepts(old.copy(revision = 1)))

        val fresh = old.copy(documentId = "fresh")
        assertFalse(invalidation.accepts(fresh))
        val committed = checkNotNull(invalidation.commit(url))
        assertTrue(invalidation.accepts(committed))
        assertEquals(fresh, committed)
        assertFalse(invalidation.accepts(old))
    }

    @Test
    fun `back and forward only accept targets from the committed page`() {
        val invalidation = BrowserPageInvalidation()
        invalidation.invalidate(owner, navigation = true)
        val outgoing = old.copy(documentId = "outgoing", url = "$url#other")
        assertFalse(invalidation.accepts(outgoing))
        val destination = "https://example.com/list"
        assertNull(invalidation.commit(destination))
        assertFalse(invalidation.accepts(outgoing))
        assertTrue(invalidation.accepts(old.copy(documentId = "back", url = destination)))
    }

    @Test
    fun `handback accepts fresh controls on the page the user reached without requiring another navigation`() {
        val manuallyOpened = old.copy(documentId = "login-result", url = "https://example.com/account")
        val invalidation = BrowserPageInvalidation()
        val handback = invalidation.invalidate(owner.copy(url = manuallyOpened.url, snapshot = manuallyOpened))
        assertEquals(manuallyOpened.url, handback.url)
        assertNull(handback.snapshot)
        assertFalse(invalidation.accepts(manuallyOpened))
        assertTrue(invalidation.accepts(manuallyOpened.copy(documentId = "agent-index")))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `navigation result waits for and returns the fresh snapshot`() = runTest {
        val invalidation = BrowserPageInvalidation()
        val panels = MutableStateFlow<BrowserPanelState?>(invalidation.invalidate(owner, navigation = true))
        var result: BrowserResult? = null
        launch { result = panels.awaitBrowserPage(owner, "navigation_observed") { true } }
        runCurrent()
        assertNull(result)
        invalidation.commit(url)
        val next = old.copy(documentId = "new-targets")
        assertTrue(invalidation.accepts(next))
        panels.value = owner.copy(snapshot = next)
        runCurrent()
        assertEquals(BrowserResult("navigation_observed", next), result)
    }

    @Test
    fun `timeout reports loading without exposing an outgoing snapshot`() = runTest {
        val panels = MutableStateFlow<BrowserPanelState?>(BrowserPageInvalidation().invalidate(owner, navigation = true))
        val result = panels.awaitBrowserPage(owner, "navigation_observed") { true }
        assertEquals("page_loading", result.status)
        assertNull(result.snapshot)
    }

    @Test
    fun `manual takeover and navigation failure interrupt the wait`() = runTest {
        val loading = BrowserPageInvalidation().invalidate(owner, navigation = true)
        val panels = MutableStateFlow<BrowserPanelState?>(loading.copy(manual = true))
        assertEquals("manual_control", panels.awaitBrowserPage(owner, "navigation_observed") { true }.status)
        val error = BrowserLoadFailure.http(url, 404, "Not Found")
        panels.value = BrowserPageInvalidation().failed(loading, error)
        assertEquals(error.toResult(), panels.awaitBrowserPage(owner, "navigation_observed") { true })
    }

    @Test
    fun `samePageUrl 归一化根路径尾部斜杠且保留路径与 hash 差异`() {
        assertTrue(samePageUrl("https://example.com", "https://example.com/"))
        assertTrue(samePageUrl("https://raw.githubusercontent.com/a/b/README", "https://raw.githubusercontent.com/a/b/README"))
        assertFalse(samePageUrl("https://example.com/form", "https://example.com/form#other"))
        assertFalse(samePageUrl("https://example.com/a", "https://example.com/b"))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `awaitBrowserPage 在快照先到但 progress 小于 100 时短等加载完成再返最终快照`() = runTest {
        val loadingOwner = owner.copy(snapshot = null, progress = 30, status = BrowserStatus.Loading)
        val panels = MutableStateFlow<BrowserPanelState?>(loadingOwner)
        var result: BrowserResult? = null
        launch { result = panels.awaitBrowserPage(loadingOwner, "ready") { true } }
        runCurrent()

        val shellSnap = BrowserSnapshot("doc1", url, "GitHub", listOf(BrowserElement(1, "link", "Sign in", "nav", "visible", false, false)), 0)
        panels.value = loadingOwner.copy(snapshot = shellSnap, progress = 60, status = BrowserStatus.Ready)
        runCurrent()
        assertNull(result, "progress < 100 时应短暂等待页面水合完成，不提前返残缺壳")

        val fullSnap = shellSnap.copy(
            elements = shellSnap.elements + BrowserElement(2, "button", "Star", "main", "visible", false, false),
            revision = 2,
        )
        panels.value = loadingOwner.copy(snapshot = fullSnap, progress = 100, status = BrowserStatus.Ready)
        runCurrent()
        assertEquals(BrowserResult("ready", fullSnap), result)
    }
}
