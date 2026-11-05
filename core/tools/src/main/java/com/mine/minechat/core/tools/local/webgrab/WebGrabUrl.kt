package com.mine.minechat.core.tools.local.webgrab

// 地址规范化：只放行 http/https，其余协议一律拒绝（进 WebView 前的唯一地址闸门）。
internal object WebGrabUrl {

    // 规范化：无协议补 https://；已有非 http 协议 / 空白 → null（调用方转可读错误）。
    fun normalize(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val withScheme = when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            t.contains("://") -> return null
            // 形如 `javascript:…` / `data:…`：冒号前缀但不是 http(s)
            t.substringBefore('/').contains(':') -> return null
            else -> "https://$t"
        }
        val scheme = withScheme.substringBefore("://").lowercase()
        val rest = withScheme.substringAfter("://")
        if (rest.isBlank()) return null
        // 协议统一小写，不让大小写变成两条缓存键
        return "$scheme://$rest"
    }
}
