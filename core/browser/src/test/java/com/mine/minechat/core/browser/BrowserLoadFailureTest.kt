package com.mine.minechat.core.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserLoadFailureTest {
    private val url = "https://example.test/list"
    private val snapshot = BrowserSnapshot("items", url, "Items", emptyList(), 1)
    private val ready = BrowserPanelState("chat", null, url, snapshot, BrowserStatus.Ready)
    private val navigation = BrowserPageInvalidation()

    @Test
    fun `http failures include the actual request and a meaningful fallback when the protocol omits the reason phrase`() {
        val missing = BrowserLoadFailure.http(url, 404, "")
        val failed = checkNotNull(navigation.failed(ready.copy(url = "$url#details"), missing))
        val receipt = failed.observationResult("items", JsonObject(emptyMap())).toToolResult(null)
        assertTrue(receipt.isError)
        val output = Json.parseToJsonElement(receipt.text).jsonObject
        assertEquals("load_failed", output.string("status"))
        assertEquals(url, output.string("url"))
        assertNull(output["elements"])
        assertEquals("http", output.getValue("error").jsonObject.string("kind"))
        assertEquals("404", output.getValue("error").jsonObject.string("code"))
        assertEquals("Not Found", output.getValue("error").jsonObject.string("description"))
        assertEquals("Account closed", BrowserLoadFailure.http(url, 410, "Account closed").description)
        assertEquals(missing, navigation.failed(failed, BrowserLoadFailure.network(url, -1, "Response failed"))?.loadFailure)
    }

    @Test
    fun `network details survive redirects when the failure arrives before the final URL`() {
        val redirected = "https://elsewhere.test/products"
        val error = BrowserLoadFailure.network(redirected, -2, "net::ERR_NAME_NOT_RESOLVED")
        val loading = navigation.invalidate(ready, navigation = true)
        assertNull(navigation.failed(loading, error))
        val failed = navigation.started(loading, redirected)
        val result = failed.observationResult(null, null)
        assertEquals(error, result.loadFailure)
        assertEquals(redirected, result.url)
        val output = Json.parseToJsonElement(result.toToolResult(null).text).jsonObject.getValue("error").jsonObject
        assertEquals("network", output.string("kind"))
        assertEquals("-2", output.string("code"))
        assertEquals("net::ERR_NAME_NOT_RESOLVED", output.string("description"))
        assertEquals("Host name lookup failed", BrowserLoadFailure.network(redirected, -2, null).description)
    }

    @Test
    fun `retry clears the old failure and a failed pending redirect cannot poison the next request`() {
        val error = BrowserLoadFailure.http(url, 503, "Overloaded")
        val failed = checkNotNull(navigation.failed(ready, error))
        val retry = navigation.invalidate(failed, navigation = true)
        assertEquals(BrowserStatus.Loading, retry.status)
        assertNull(navigation.started(retry, url).loadFailure)

        assertNull(navigation.failed(retry, BrowserLoadFailure.network("$url/old", -8, "Timeout")))
        val next = navigation.invalidate(retry, "$url/new", navigation = true)
        assertNull(navigation.failureAt(next, "$url/old"))
        assertNull(navigation.started(next, "$url/new").loadFailure)
    }

    @Test
    fun `late error and finish for the departing page do not fail the next open`() {
        val loading = navigation.invalidate(ready, "$url/new", navigation = true)
        val late = BrowserLoadFailure.network(url, -8, "net::ERR_TIMED_OUT")
        assertNull(navigation.failed(loading, late))
        assertNull(navigation.failureAt(loading, url, finished = true))
        assertNull(navigation.started(loading, "$url/new").loadFailure)
    }

    @Test
    fun `canceled certificate challenges belong to the matching main frame finish and successful commits discard them`() {
        val secure = "https://secure.test/start"
        val page = navigation.invalidate(ready, secure, navigation = true)
        val challenge = BrowserLoadFailure.tls(secure, 3)
        assertNull(navigation.failed(page, challenge))
        assertNull(navigation.failed(page, BrowserLoadFailure.tls("https://widget.test/image", 1)))
        assertNull(navigation.failureAt(page, url, finished = true))
        val failed = checkNotNull(navigation.failureAt(page, secure, finished = true))
        assertEquals("tls", failed.loadFailure?.kind)
        assertEquals("Certificate authority is not trusted", failed.loadFailure?.description)

        val retry = navigation.invalidate(failed, navigation = true)
        assertNull(navigation.failed(retry, challenge))
        assertNull(navigation.failureAt(retry, secure))
        assertNull(navigation.failureAt(retry, secure, finished = true))
    }
}
