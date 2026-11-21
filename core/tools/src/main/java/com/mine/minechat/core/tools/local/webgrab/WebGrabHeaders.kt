package com.mine.minechat.core.tools.local.webgrab

// 请求头与站点拒绝状态的纯逻辑：真实 UA（只剥 `; wv`）+ Referer/Accept-Language + 拒绝态识别。
internal object WebGrabHeaders {

    // 默认接受语言（中文站点 + 英文兜底）。
    const val ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8"

    // 剥掉系统真实 UA 里的 `; wv` WebView 标记；版本号保留真实值（伪造会与 client hints 矛盾）。
    fun normalizeUserAgent(defaultUa: String): String {
        val ua = defaultUa.trim()
        if (ua.isEmpty()) return ua
        return ua.replace("; wv)", ")").replace("; wv ", " ").trim()
    }

    // 站点根（scheme://host[:port]/），用于预热与 Referer；解析不出返回 null。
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

    // 目标页请求头：带 Referer（站点根）与 Accept-Language。
    fun headersFor(targetUrl: String): Map<String, String> {
        val headers = linkedMapOf("Accept-Language" to ACCEPT_LANGUAGE)
        originOf(targetUrl)?.let { headers["Referer"] = it }
        return headers
    }

    // 预热用头：只带语言，不带 Referer（模拟地址栏首次进入）。
    fun warmUpHeaders(): Map<String, String> = linkedMapOf("Accept-Language" to ACCEPT_LANGUAGE)

    // 是否属于「站点拒绝」而非正常页面：429/403/503 拿到的都是错误页。
    fun isRejected(status: Int): Boolean = status == 429 || status == 403 || status == 503

    // 是否值得「预热后重试」：只对拒绝态重试，404/500 重试无意义。
    fun shouldWarmUpRetry(status: Int): Boolean = isRejected(status)

    // 拒绝态的可读说明（给模型看，能转述成「不是正文」）。
    fun rejectionHint(status: Int): String = when (status) {
        429 -> "HTTP 429 请求过多：站点限流拦截了这次访问"
        403 -> "HTTP 403 拒绝访问：站点的反爬策略拦住了这次访问"
        503 -> "HTTP 503 服务不可用：站点前置防护（盾墙/人机校验）拦住了这次访问"
        else -> "HTTP $status：站点没有返回正常页面"
    }
}
