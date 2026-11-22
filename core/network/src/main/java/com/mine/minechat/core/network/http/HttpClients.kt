package com.mine.minechat.core.network.http

import com.mine.minechat.core.network.debug.NetworkDebugInterceptor
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

// 全应用 OkHttp 客户端的唯一装配点：base 共享连接池 + 抓包拦截器 + 统一建连/写超时，各站点 derived 只覆写读超时
class HttpClients(
    debugInterceptor: NetworkDebugInterceptor,
) {
    // 共享基座：连接池（5 条 / 5 分钟）+ 应用层/网络层双段抓包拦截器 + 建连 30s / 写 30s；读超时 60s 只作兜底，使用点须显式覆写
    val base: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
        .addInterceptor(debugInterceptor)
        .addNetworkInterceptor(debugInterceptor.wireHeadersInterceptor)
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    // 派生站点客户端：共享 base 的连接池/线程池/拦截器，只覆写读超时（0 = 永不超时，仅限长挂连接）
    fun derived(readTimeoutSeconds: Long, configure: OkHttpClient.Builder.() -> Unit = {}): OkHttpClient =
        base.newBuilder()
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .apply(configure)
            .build()
}