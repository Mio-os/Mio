package com.mine.minechat.core.tools.local.webgrab

/**
 * 请求头与站点拒绝状态的**纯逻辑**（零 Android ⇒ JVM 可测）。
 *
 * 为什么需要这一层：真机实测「自带浏览器能开、只有本工具 429」——站点的 WAF 认得出
 * 工具与浏览器的差别。差别就集中在这里能修的三处：
 *  1. **UA 与 client hints 自洽**：Chromium 的 `Sec-CH-UA` 按真实内核版本自动发送，
 *     手写一个假版本号会与之矛盾（UA 说 124、hints 说 153 = 最硬的 bot 信号）。
 *     ⇒ UA 一律取系统真实值，只剥掉 `; wv` 标记（WebView 标识）。
 *  2. **缺浏览器必带的头**：`Accept-Language`（真实浏览器必发）、`Referer`（站内跳转必带）。
 *  3. **空 cookie 罐直取深层页**：这类站点常在首页下发反爬 cookie；浏览器早就有，
 *     工具冷启动没有 ⇒ 先访一次站点根做「预热」，再取目标页。
 */
internal object WebGrabHeaders {

    /** 默认接受语言（与中文站点 + 英文兜底的常见浏览器配置一致）。 */
    const val ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8"

    /**
     * 把系统真实 UA 里的 WebView 标记剥掉。
     *
     * `WebSettings.getDefaultUserAgent()` 形如
     * `Mozilla/5.0 (Linux; Android 16; RMX3823 Build/…) AppleWebKit/… Chrome/153.0.0.0 Mobile Safari/537.36`，
     * 且**通常已不带 `; wv`**；若带了就剥掉——去掉它才与同机 Chrome 的外观一致，
     * 而**版本号必须保留真实值**（伪造即与 client hints 矛盾）。
     */
    fun normalizeUserAgent(defaultUa: String): String {
        val ua = defaultUa.trim()
        if (ua.isEmpty()) return ua
        return ua.replace("; wv)", ")").replace("; wv ", " ").trim()
    }

    /** 站点根（`scheme://host[:port]/`），用于预热与 Referer；解析不出返回 null。 */
    fun originOf(url: String): String? {
        val scheme = when {
            url.startsWith("https://", true) -> "https"
            url.startsWith("http://", true) -> "http"
            else -> return null
        }
        val rest = url.substringAfter("://")
        val hostPort = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (hostPort.isBlank()) return null
        return "$scheme://$hostPort/"
    }

    /** 目标页请求头：带 Referer（站点根）与 Accept-Language；预热本身的 Referer 不带（就是首次访问）。 */
    fun headersFor(targetUrl: String): Map<String, String> {
        val headers = linkedMapOf("Accept-Language" to ACCEPT_LANGUAGE)
        originOf(targetUrl)?.let { headers["Referer"] = it }
        return headers
    }

    /** 预热用头：只带语言，**不带 Referer**（模拟地址栏首次进入）。 */
    fun warmUpHeaders(): Map<String, String> = linkedMapOf("Accept-Language" to ACCEPT_LANGUAGE)

    /**
     * 是否属于「站点拒绝」而非正常页面：429 限流、403 封禁、503 盾墙挑战。
     * 这几个状态拿到的都是错误页，不能当成正文回给模型。
     */
    fun isRejected(status: Int): Boolean = status == 429 || status == 403 || status == 503

    /** 是否值得「预热后重试」：只对拒绝态重试一次，其他错误（404/500）重试无意义。 */
    fun shouldWarmUpRetry(status: Int): Boolean = isRejected(status)

    /** 拒绝态的可读说明（给模型看，必须能转述成「不是正文」）。 */
    fun rejectionHint(status: Int): String = when (status) {
        429 -> "HTTP 429 请求过多：站点限流拦截了这次访问"
        403 -> "HTTP 403 拒绝访问：站点的反爬策略拦住了这次访问"
        503 -> "HTTP 503 服务不可用：站点前置防护（盾墙/人机校验）拦住了这次访问"
        else -> "HTTP $status：站点没有返回正常页面"
    }
}
