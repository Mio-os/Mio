package com.mine.minechat.core.browser

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class BrowserTextSample(
    val present: Boolean?,
    val snapshot: BrowserSnapshot?,
    val text: String?,
)

internal suspend fun BrowserBridge?.confirmBrowserText(
    waitText: String,
    receipt: JsonObject?,
    active: () -> Boolean,
    current: () -> BrowserPanelState?,
): BrowserResult {
    val observe = buildJsonObject {
        put("op", "observe")
        put("waitText", waitText)
        receipt?.get("frameWait")?.let { put("frameWait", it) }
    }
    val result = awaitNewBrowserText(receipt?.boolean("waitTextPresentBefore"), active) {
        val reply = this?.request(observe)
        BrowserTextSample(reply?.boolean("waitTextPresent"), current()?.snapshot, reply?.string("text"))
    }
    return if (result.snapshot == null) result.copy(snapshot = current()?.snapshot) else result
}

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
