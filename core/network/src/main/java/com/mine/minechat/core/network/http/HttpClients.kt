package com.mine.minechat.core.network.http

import com.mine.minechat.core.network.debug.NetworkDebugInterceptor
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 全应用 OkHttp 客户端的**唯一装配点**（2026-09-25，性能债务 #5）。
 *
 * 病根：此前 7 处各自 `OkHttpClient.Builder()` 从零建客户端 —— 每个都自带独立连接池与线程池，
 * keep-alive 连接无法跨站点复用（同一 provider「先取模型列表再聊天」要重新握手），线程数随站点数线性增长。
 * 现在：一个 [base]（共享连接池 + 抓包拦截器 + 统一建连/写超时）+ 各站点 [derived] 只覆写自己的读超时。
 *
 * 三条**经实验确认**的前提（探针与结论见 `design/docs/性能/性能技术实现.md` §11.1 #5 行）：
 * 1. `newBuilder()` 共享 `ConnectionPool` 与 `Dispatcher`（身份相等，不是拷贝）；
 * 2. **超时跟调用方走，不跟建连者走** —— 复用一条由 `readTimeout(0)` 客户端留下的连接时，生效的仍是
 *    调用方自己的读超时。故「MCP 的 0（永不超时）/ 嵌入的 60s」这类差异不构成共享障碍；
 * 3. `Dispatcher` 的 `maxRequests` 门只拦 `enqueue()`，本仓各站点全为 `execute()`（同步），不会排队。
 *
 * ⚠ **不要再写 `OkHttpClient.Builder()`**：新增站点请走 [derived]；core:tools 那一侧（与 core:network 无
 * 编译期依赖，只能按类型取客户端）也一律 `注入的 base.newBuilder()`，目的同样是共享连接池。
 */
class HttpClients(
    debugInterceptor: NetworkDebugInterceptor,
) {
    /**
     * 共享基座：连接池（5 条空闲 / 5 分钟 keep-alive）+ 抓包拦截器 + 统一建连 30s / 写 30s。
     *
     * 读超时**在这里只作兜底**（60s，长于本仓所有非流式站点的读超时），使用点必须显式覆写：
     * 漏写时宁可按最宽容站点走，也不要静默拿到 OkHttp 默认的 10s（长 prompt / 大批量嵌入会误杀）。
     */
    val base: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
        .addInterceptor(debugInterceptor)
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /**
     * 派生一个站点客户端：共享 [base] 的连接池 / 线程池 / 拦截器，只覆写读超时
     * （[readTimeoutSeconds] = 0 表示永不超时，**仅限** MCP 这类长挂连接；普通请求不要用 0）。
     * [configure] 供个别站点追加差异（如抓页面的站点把建连收紧到 15s）。
     */
    fun derived(readTimeoutSeconds: Long, configure: OkHttpClient.Builder.() -> Unit = {}): OkHttpClient =
        base.newBuilder()
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .apply(configure)
            .build()
}