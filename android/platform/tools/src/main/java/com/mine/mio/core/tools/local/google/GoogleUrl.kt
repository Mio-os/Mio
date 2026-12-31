package com.mine.mio.core.tools.local.google

import java.net.URLEncoder

// 谷歌查询 URL 拼装与参数钳制（纯 Kotlin，三端共用）。
object GoogleUrl {

    val TIME_RANGES = linkedMapOf(
        "past_hour" to "qdr:h",
        "past_day" to "qdr:d",
        "past_week" to "qdr:w",
        "past_month" to "qdr:m",
        "past_year" to "qdr:y",
    )

    const val MIN_RESULTS = 1
    const val MAX_RESULTS = 10
    const val MIN_PAGE = 1
    const val MAX_PAGE = 10

    fun clampResults(n: Int): Int = n.coerceIn(MIN_RESULTS, MAX_RESULTS)

    fun clampPage(p: Int): Int = p.coerceIn(MIN_PAGE, MAX_PAGE)

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun searchUrl(
        query: String,
        numResults: Int,
        timeRange: String? = null,
        site: String? = null,
        page: Int = 1,
        language: String? = null,
        region: String? = null,
    ): String {
        val q = if (!site.isNullOrBlank()) "site:${site.trim()} $query" else query
        val num = clampResults(numResults)
        val start = (clampPage(page) - 1) * num
        val lang = language?.trim()?.takeIf { it.isNotBlank() }
        val sb = StringBuilder("https://www.google.com/search?q=").append(enc(q))
            .append("&num=").append(num + 5)
        sb.append("&hl=").append(lang ?: "en")
        if (lang != null) sb.append("&lr=lang_").append(lang)
        region?.trim()?.takeIf { it.isNotBlank() }?.let { sb.append("&gl=").append(it) }
        if (start > 0) sb.append("&start=").append(start)
        timeRange?.trim()?.takeIf { it.isNotBlank() }?.let { tr ->
            TIME_RANGES[tr]?.let { sb.append("&tbs=").append(it) }
        }
        return sb.toString()
    }

    fun newsUrl(query: String, numResults: Int): String =
        "https://www.google.com/search?q=" + enc(query) +
            "&hl=en&tbm=nws&num=" + (clampResults(numResults) + 5)

    fun imagesUrl(query: String): String =
        "https://www.google.com/search?q=" + enc(query) + "&hl=en&tbm=isch"

    fun lensByUrl(imageUrl: String): String =
        "https://lens.google.com/uploadbyurl?url=" + enc(imageUrl) + "&hl=en"

    const val LENS_HOME_URL = "https://images.google.com/?hl=en"

    const val SOCS_COOKIE_NAME = "SOCS"
    const val SOCS_COOKIE_VALUE =
        "CAISHAgBEhJnd3NfMjAyMzA4MTAtMDMtMDAtcHJpdmFjeS5wcm9maWxlX2Nvb2tpZV9leGFtcHRlZBqCAkNvbnNlbnRfQ29va2llEiABSgEZAioAAhgAYgAAigAAWAAqAGIAAJIAAJAAaIAA"
    const val SOCS_COOKIE_HEADER =
        "$SOCS_COOKIE_NAME=$SOCS_COOKIE_VALUE; Path=/; Domain=.google.com; Secure"
}
