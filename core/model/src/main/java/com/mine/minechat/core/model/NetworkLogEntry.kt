package com.mine.minechat.core.model

/**
 * 网络抓包条目：一次 HTTP 请求的方法 / URL / 请求头 / 请求体 + 响应状态码 / 响应头 / 耗时 / 错误。
 * 响应体本期不记录（SSE 流式正文无上限，需要时再经三通管补）；
 * 敏感头（Authorization / x-api-key 等）在采集端已打码。
 */
data class NetworkLogEntry(
    val id: String,
    /** 请求发起时刻（epochMillis）。 */
    val timestamp: Long,
    val method: String,
    val url: String,
    val requestHeaders: Map<String, String> = emptyMap(),
    /** 请求体文本（超过采集上限会截断，见 [requestBodyTruncated]）；GET / 无体为 null。 */
    val requestBody: String? = null,
    /** 请求体超长被采集端截断（导出的不是完整请求体）；恒 false 表示原文完整。 */
    val requestBodyTruncated: Boolean = false,
    /** 响应状态码；未收到响应（进行中 / 失败）为 null。 */
    val responseCode: Int? = null,
    val responseHeaders: Map<String, String> = emptyMap(),
    /** 全程耗时毫秒；未结束为 null。 */
    val durationMs: Long? = null,
    /** 传输层错误信息（连接失败 / 超时等）；正常为 null。 */
    val error: String? = null,
) {
    companion object {
        /**
         * 请求体采集上限（**字符数**，非字节）：采集端 `NetworkDebugInterceptor` 超限截断 +
         * 详情页请求体树解析门槛**共用此唯一权威值**（历史上两处各写 20 万，改成只动一边会出现
         * 「存了却永远不显示树」的静默错配）。1M 字符 ≈ 中文 3MB UTF-8；内存上界由
         * `NetworkLogStore` 的条数 + 正文字符总预算共同兜住。
         */
        const val REQUEST_BODY_MAX_CHARS = 1_000_000
    }
}
