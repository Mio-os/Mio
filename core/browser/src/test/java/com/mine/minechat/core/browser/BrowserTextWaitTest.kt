package com.mine.minechat.core.browser

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BrowserTextWaitTest {
    @Test
    fun `preexisting text and unknown baseline never confirm the action`() = runTest {
        for (baseline in listOf(true, null)) {
            val result = awaitNewBrowserText(baseline, active = { true }) {
                error("Text must be known absent before trying to confirm its appearance")
            }
            assertEquals("result_unconfirmed", result.status)
        }
    }

    @Test
    fun `text absent before action can appear on a later poll in a new document`() = runTest {
        val arrived = BrowserSnapshot("new-doc", "https://example.com/results", "Results", emptyList(), 0)
        val samples = listOf(
            BrowserTextSample(null, null, null),
            BrowserTextSample(false, arrived, "Loading"),
            BrowserTextSample(true, arrived, "New result"),
        ).iterator()
        val result = awaitNewBrowserText(false, active = { true }) { samples.next() }
        assertEquals("expected_text_observed", result.status)
        assertEquals(arrived, result.snapshot)
        assertEquals("New result", result.text)
    }

    @Test
    fun `timeout returns unconfirmed and retains the last available evidence`() = runTest {
        val sample = BrowserTextSample(false, null, "Web Form")
        val result = awaitNewBrowserText(false, active = { true }) { sample }
        assertEquals("result_unconfirmed", result.status)
        assertEquals("Web Form", result.text)
    }

    @Test
    fun `missing reply is bounded by the wait deadline`() = runTest {
        val result = awaitNewBrowserText(false, active = { true }) { awaitCancellation() }
        assertEquals("result_unconfirmed", result.status)
    }

    @Test
    fun `manual takeover during a poll prevents confirming a matching reply`() = runTest {
        var active = true
        val result = awaitNewBrowserText(false, active = { active }) {
            active = false
            BrowserTextSample(true, null, "New result")
        }
        assertEquals("result_unconfirmed", result.status)
    }
}
