package com.mine.minechat.core.model

/**
 * 网络抓包条目：一次 HTTP 请求的方法 / URL / 请求头 / 请求体 + 响应状态码 / 响应头 / 耗时 / 错误，
 * 以及**响应体**（调试开关「记录 HTTP 响应体」开启时才采集，见 [responseBody]）。
 *
 * 响应体采集走三通管（拦截器包一层 tee），流式 SSE 也是**边读边抄**，故流式请求同样能看到
 * 每一个 chunk 的原文；采集端按 [RESPONSE_BODY_MAX_CHARS] 截断，二进制响应（图片 / 音频）不采集正文。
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
    /**
     * 响应体文本：null = **未采集**（开关关 / 二进制响应 / 无响应体响应），空串 = 已采集但服务端没吐正文。
     * 流式响应到达期间是**增量增长**的（采集端每 ~250ms 回写一次），[responseBodyDone] 为 true 即定稿。
     */
    val responseBody: String? = null,
    /** 响应体超长被采集端截断（只保留前段）；恒 false 表示原文完整。 */
    val responseBodyTruncated: Boolean = false,
    /** 响应体实际到达字节数（截断后仍继续计数，用于展示真实体积）；未采集为 0。 */
    val responseBodyBytes: Long = 0,
    /** 响应体是否已收口（EOF / 停止 / 异常断开都算收口）；false 且 [responseBody] 非 null = 接收中。 */
    val responseBodyDone: Boolean = false,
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

        /**
         * 响应体采集上限（**字符数**）：流式正文远短于请求体（一次回复通常几十 KB），50 万字符
         * ≈ 中文 1.5MB，足够容纳超长思考流 + 工具分片；超出只保留前段并置 truncated，
         * 但**字节计数继续**（体积要如实）。上限同样参与 `NetworkLogStore` 的总预算。
         */
        const val RESPONSE_BODY_MAX_CHARS = 500_000
    }
}