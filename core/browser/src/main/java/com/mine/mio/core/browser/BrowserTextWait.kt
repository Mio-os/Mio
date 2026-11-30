package com.mine.mio.core.browser

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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
