package com.mine.minechat.core.model

// 网络抓包条目：一次 HTTP 请求/响应的完整调试信息；响应体仅在调试开关开启时采集（流式边读边抄，敏感头已打码）
data class NetworkLogEntry(
    val id: String,
    // 请求发起时刻（epochMillis）
    val timestamp: Long,
    val method: String,
    val url: String,
    val requestHeaders: Map<String, String> = emptyMap(),
    // 私有缓存中的原始请求字节数；null 表示未采集。正文按 id 读取。
    val requestBodyBytes: Long? = null,
    val requestBodyCaptureFailed: Boolean = false,
    // 响应状态码；未收到响应（进行中 / 失败）为 null
    val responseCode: Int? = null,
    val responseHeaders: Map<String, String> = emptyMap(),
    // 响应体文本：null = 未采集，空串 = 已采集但无正文；流式到达期间增量增长，responseBodyDone = true 即定稿
    val responseBody: String? = null,
    // 响应体超长被采集端截断（只保留前段）
    val responseBodyTruncated: Boolean = false,
    // 响应体实际到达字节数（截断后仍继续计数）；未采集为 0
    val responseBodyBytes: Long = 0,
    // 响应体是否已收口（EOF / 停止 / 异常断开都算收口）
    val responseBodyDone: Boolean = false,
    // 全程耗时毫秒；未结束为 null
    val durationMs: Long? = null,
    // 传输层错误信息（连接失败 / 超时等）；正常为 null
    val error: String? = null,
) {
    companion object {
        // 响应体采集上限（字符数）：超出只保留前段并置 truncated，但字节计数继续（体积要如实）
        const val RESPONSE_BODY_MAX_CHARS = 500_000
    }
}
