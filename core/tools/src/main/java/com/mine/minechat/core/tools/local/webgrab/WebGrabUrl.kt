package com.mine.minechat.core.tools.local.webgrab

/**
 * 地址规范化（纯 Kotlin，零 Android ⇒ JVM 可测）。
 *
 * 只放行 `http://` / `https://`；其余协议（`file:` / `content:` / `javascript:` / `data:`）
 * 一律拒绝——这是「进 WebView 之前」的唯一一道地址闸门：把模型给的任意串直接 `loadUrl`
 * 等于开了本地文件读取与页内脚本执行面，必须在工具层就截住。
 */
internal object WebGrabUrl {

    /**
     * 规范化：无协议补 `https://`；已有非 http 协议返回 null（调用方转可读错误）。
     * 空白与空串 → null。
     */
    fun normalize(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val withScheme = when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            t.contains("://") -> return null
            // 形如 `javascript:alert(1)` / `data:text/html,…`：冒号前缀但不是 http(s)
            t.substringBefore('/').contains(':') -> return null
            else -> "https://$t"
        }
        val scheme = withScheme.substringBefore("://").lowercase()
        val rest = withScheme.substringAfter("://")
        if (rest.isBlank()) return null
        // 协议统一小写：`HTTPS://x` 与 `https://x` 是同一个地址，不让大小写变成两条缓存键
        return "$scheme://$rest"
    }
}
