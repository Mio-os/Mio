package com.mine.minechat.core.network.transport

import com.mine.minechat.core.model.Provider

/**
 * 端点解析唯一收口（transport 层）。
 *
 * 病根：`baseUrl(provider)` 曾在 embedding / rerank / imagegen / model 四处逐字重复，
 * `path(provider)` 在 chat 与 model 各一份——改默认地址兜底规则要改 N 处，漏一处就是某个能力
 * 静默打到默认 OpenAI 地址。
 *
 * **只做地址拼接，不碰协议语义**：Gemini 那种 `模型名进路径 + ?alt=sse` 的拼法留在能力侧
 * （协议开关不是 endpoint 的事），本件只保证「基址 + 路径」两段的口径唯一。
 */
internal object Endpoint {

    /**
     * 基址：配置优先、类型默认兜底，去尾斜杠。
     *
     * 去尾斜杠是刚需——用户粘 `https://api.x.com/v1/` 带尾斜杠时，拼出的 `//models` 会被部分网关判 404。
     */
    fun baseUrl(provider: Provider): String =
        provider.baseUrl.ifBlank { provider.type.defaultBaseUrl }.trimEnd('/')

    /**
     * 端点路径：配置优先、类型默认兜底，规范前导斜杠（空路径返回空串，调用方直接接在基址后）。
     *
     * 与 [baseUrl] 的分工：基址去尾、路径去头，两侧各让一步 ⇒ 拼接处恰好一个斜杠，不多不少。
     */
    fun path(provider: Provider): String {
        val p = provider.path.ifBlank { provider.type.defaultPath }.trimStart('/')
        return if (p.isEmpty()) "" else "/$p"
    }

    /** 常用组合：`{baseUrl}{path}`（多数能力的端点就这两段）。 */
    fun url(provider: Provider): String = baseUrl(provider) + path(provider)
}
