package com.mine.mio.core.model

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

// 统一 HTTP/HTTPS URL 格式校验原语（与 Rust `mio-llm/src/url_validate.rs` 及 Desktop `shared/validation.ts` 1:1 对齐）。
// 校验通过返回 null；失败返回人类可读中文错误文案。
fun validateHttpUrl(raw: String, label: String = "Base URL"): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
        return "请填写 $label"
    }
    if (trimmed.any { it.isWhitespace() || Character.isSpaceChar(it) }) {
        return "$label 格式无效：不能包含空格或换行"
    }
    if (raw.any { it.isISOControl() }) {
        return "$label 格式无效：不能包含控制字符"
    }
    val uri = try {
        URI(trimmed)
    } catch (_: URISyntaxException) {
        return "$label 格式无效：必须是以 http:// 或 https:// 开头的完整地址"
    }
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme.isNullOrBlank()) {
        return "$label 格式无效：必须是以 http:// 或 https:// 开头的完整地址"
    }
    if (scheme != "http" && scheme != "https") {
        return "$label 格式无效：仅支持 http:// 或 https:// 协议（当前为 $scheme://）"
    }
    if (uri.isOpaque) {
        return "$label 格式无效：必须是以 http:// 或 https:// 开头的完整地址"
    }
    val host = uri.host?.trim()
    if (host.isNullOrEmpty()) {
        return "$label 格式无效：缺少有效的主机名"
    }
    if (uri.port != -1 && uri.port !in 1..65535) {
        return "$label 格式无效：端口号无效（必须在 1 到 65535 之间）"
    }
    return null
}

// 校验可选 HTTP/HTTPS URL（留空放行走协议默认地址，非空严格按 `validateHttpUrl` 校验）。
fun validateOptionalHttpUrl(raw: String, label: String = "Base URL"): String? {
    if (raw.trim().isEmpty()) return null
    return validateHttpUrl(raw, label)
}
