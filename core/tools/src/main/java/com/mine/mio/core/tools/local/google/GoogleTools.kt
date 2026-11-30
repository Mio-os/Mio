package com.mine.mio.core.tools.local.google

import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.tools.local.webgrab.GrabFormat
import com.mine.mio.core.tools.local.webgrab.GrabOutcome
import com.mine.mio.core.tools.local.webgrab.WebPageFetcher
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import com.mine.mio.core.domain.coroutines.runSuspendCatching

/**
 * 谷歌工具组的平台能力端口：
 * - Android 由 `core:tools-android`（离屏 WebView + CookieManager + GoogleLensSession）实现；
 * - Windows / Linux 由 `core:browser-core`（CDP 离屏 Tab + Network.setCookie + DOM.setFileInputFiles）实现。
 */
interface GooglePlatformDeps {
    fun fetcher(): WebPageFetcher
    suspend fun plantConsentCookie()
    suspend fun uploadLensImage(imageBytes: ByteArray): GrabOutcome

    companion object {
        const val SOCS_COOKIE_NAME = "SOCS"
        const val SOCS_COOKIE_VALUE =
            "CAISHAgBEhJnd3NfMjAyMzA4MTAtMDMtMDAtcHJpdmFjeS5wcm9maWxlX2Nvb2tpZV9leGFtcHRlZBqCAkNvbnNlbnRfQ29va2llEiABSgEZAioAAhgAYgAAigAAWAAqAGIAAJIAAJAAaIAA"
        const val SOCS_COOKIE_HEADER =
            "$SOCS_COOKIE_NAME=$SOCS_COOKIE_VALUE; Path=/; Domain=.google.com; Secure"
    }
}

internal class GoogleGrabber(
    private val deps: GooglePlatformDeps,
    private val cache: GoogleCache,
) {
    suspend fun grabStructured(
        cacheKey: String,
        url: String,
        produceJs: String,
        format: (json: String) -> String?,
    ): ToolResultContent {
        val now = System.currentTimeMillis()
        cache.get(cacheKey, now)?.let { return ToolResultContent(it.text + CACHE_NOTE) }

        val wait = cache.cooldownRemaining(now)
        if (wait > 0) delay(wait)
        runSuspendCatching { deps.plantConsentCookie() }
        cache.markGrab(System.currentTimeMillis())

        return when (val outcome = deps.fetcher().fetch(url, GrabFormat.Custom(produceJs))) {
            is GrabOutcome.Fail -> fail(outcome.message)
            is GrabOutcome.Ok -> {
                GoogleJson.blockedMessage(outcome.finalUrl, outcome.text)?.let { return fail(it) }
                val formatted = format(outcome.text)
                if (formatted == null) {
                    ToolResultContent(GoogleJson.fallbackText(GoogleJson.rawOf(outcome.text)))
                } else {
                    cache.put(cacheKey, formatted, System.currentTimeMillis())
                    ToolResultContent(formatted)
                }
            }
        }
    }

    suspend fun uploadAndFormatLens(imageBytes: ByteArray): ToolResultContent {
        val now = System.currentTimeMillis()
        val wait = cache.cooldownRemaining(now)
        if (wait > 0) delay(wait)
        runSuspendCatching { deps.plantConsentCookie() }
        cache.markGrab(System.currentTimeMillis())

        return when (val outcome = deps.uploadLensImage(imageBytes)) {
            is GrabOutcome.Fail -> fail(outcome.message)
            is GrabOutcome.Ok -> {
                GoogleJson.blockedMessage(outcome.finalUrl, outcome.text)?.let { return fail(it) }
                val formatted = GoogleJson.formatLensOrNull(outcome.text)
                if (formatted == null) {
                    ToolResultContent(GoogleJson.fallbackText(GoogleJson.rawOf(outcome.text)))
                } else {
                    ToolResultContent(formatted)
                }
            }
        }
    }

    private fun fail(message: String): ToolResultContent = ToolResultContent("❌ $message", isError = true)

    companion object {
        const val CACHE_NOTE = "\n\n（缓存命中，10 分钟内的相同查询）"
    }
}

internal fun jsonStr(json: JsonElement?, default: String = ""): String =
    runCatching { json?.jsonPrimitive?.contentOrNull }.getOrNull() ?: default

internal fun jsonInt(json: JsonElement?, default: Int): Int =
    runCatching { json?.jsonPrimitive?.contentOrNull?.toIntOrNull() }.getOrNull() ?: default

/**
 * 跨平台谷歌工具组唯一装配入口（Android / Windows / Linux 共用）。
 */
fun googleTools(
    deps: GooglePlatformDeps,
    bases: List<File>,
    media: MediaRepository? = null,
    messages: MessageRepository? = null,
): List<Tool> {
    val cache = GoogleCache()
    val grabber = GoogleGrabber(deps, cache)
    return listOf(
        GoogleSearchTool(grabber),
        GoogleNewsTool(grabber),
        GoogleImagesTool(grabber),
        GoogleLensTool(grabber, bases, media, messages),
    )
}
