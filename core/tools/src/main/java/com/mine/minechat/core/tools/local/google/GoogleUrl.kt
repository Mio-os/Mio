package com.mine.minechat.core.tools.local.google

import java.net.URLEncoder

// 谷歌查询 URL 拼装与参数钳制（纯 Kotlin，JVM 可测）。
// 语义照搬 noapi-google-search-mcp 的参数设计：num/page 1–10、tbs 时间过滤、site 拼进 q、lr/hl/gl。
internal object GoogleUrl {

    // Google 的时间过滤参数值（tbs）。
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

    // 网页搜索：q/num/start/tbs/lr/hl/gl；site 限定拼进查询词（Google 官方语法）。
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

    // 新闻搜索：tbm=nws，同 SERP 壳。
    fun newsUrl(query: String, numResults: Int): String =
        "https://www.google.com/search?q=" + enc(query) +
            "&hl=en&tbm=nws&num=" + (clampResults(numResults) + 5)

    // 图片搜索：tbm=isch。
    fun imagesUrl(query: String): String =
        "https://www.google.com/search?q=" + enc(query) + "&hl=en&tbm=isch"

    // Lens URL 通道：公开可访问的图片直链。
    fun lensByUrl(imageUrl: String): String =
        "https://lens.google.com/uploadbyurl?url=" + enc(imageUrl) + "&hl=en"

    // Lens 上传流入口页。
    const val LENS_HOME_URL = "https://images.google.com/?hl=en"
}
