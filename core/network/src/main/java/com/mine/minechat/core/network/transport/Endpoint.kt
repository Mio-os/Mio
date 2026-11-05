package com.mine.minechat.core.network.transport

import com.mine.minechat.core.model.Provider

// 端点解析唯一收口（transport 层）：只做「基址 + 路径」两段拼接，协议语义留在能力侧
internal object Endpoint {

    // 基址：配置优先、类型默认兜底，去尾斜杠（防拼出 // 被 404）
    fun baseUrl(provider: Provider): String =
        provider.baseUrl.ifBlank { provider.type.defaultBaseUrl }.trimEnd('/')

    // 端点路径：配置优先、类型默认兜底，规范前导斜杠（空路径返回空串）
    fun path(provider: Provider): String {
        val p = provider.path.ifBlank { provider.type.defaultPath }.trimStart('/')
        return if (p.isEmpty()) "" else "/$p"
    }

    // 常用组合：{baseUrl}{path}
    fun url(provider: Provider): String = baseUrl(provider) + path(provider)
}
