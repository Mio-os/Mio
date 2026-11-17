package com.mine.minechat.core.browser

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal data class BrowserTextSample(
    val present: Boolean?,
    val snapshot: BrowserSnapshot?,
    val text: String?,
)

/** Only a known absent baseline can establish that the expected text appeared after dispatch. */
internal suspend fun awaitNewBrowserText(
    presentBefore: Boolean?,
    active: () -> Boolean,
    observe: suspend () -> BrowserTextSample,
): BrowserResult {
    if (presentBefore != false) return BrowserResult("result_unconfirmed")
    var lastSample: BrowserTextSample? = null
    val confirmed = withTimeoutOrNull(2_500) {
        while (active()) {
            val sample = observe()
            if (!active()) return@withTimeoutOrNull null
            lastSample = sample
            if (sample.present == true) return@withTimeoutOrNull sample
            delay(110)
        }
        null
    }
    return if (confirmed != null) {
        BrowserResult("expected_text_observed", confirmed.snapshot, confirmed.text)
    } else {
        BrowserResult("result_unconfirmed", lastSample?.snapshot, lastSample?.text)
    }
}
