package com.mine.mio.core.model

import kotlinx.serialization.Serializable

enum class WebSearchEngine(val label: String) {
    ZHIPU("智谱"), BRAVE("Brave"), EXA("Exa"), DEEPSEEK("DeepSeek"), SEARXNG("SearXNG"),
}

@Serializable
data class WebSearchConnection(
    val engine: WebSearchEngine = WebSearchEngine.ZHIPU,
    val apiKey: String = "",
    val instanceUrl: String = "",
    val zhipuEngine: String = "search_pro",
) {
    val configured: Boolean
        get() = when (engine) {
            WebSearchEngine.SEARXNG -> validateWebSearchInstanceUrl(engine, instanceUrl) == null && runCatching {
                val uri = java.net.URI(instanceUrl.trim())
                uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
            }.getOrDefault(false)
            WebSearchEngine.ZHIPU -> apiKey.isNotBlank() && zhipuEngine.isNotBlank()
            else -> apiKey.isNotBlank()
        }
}

@Serializable
data class WebSearchService(
    val id: String,
    val toolName: String,
    val displayName: String,
    val connection: WebSearchConnection,
    val description: String = "",
    val enabled: Boolean = true,
) {
    val available: Boolean get() = enabled && connection.configured

    val toolDescription: String
        get() = "${displayName}（${connection.engine.label}）：" +
            description.ifBlank { "搜索公开网页，返回标题、链接、摘要和可用的发布日期。" }
}

val WebSearchToolNamePattern = Regex("[A-Za-z][A-Za-z0-9_-]{0,63}")

// 校验联网搜索引擎实例地址（委托 HttpUrlValidation.kt 唯一原语，与 Rust / Desktop 1:1 对齐）：
// SEARXNG 必填合法 HTTP/HTTPS URL；其余引擎留空放行走默认端点、非空严格校验。
fun validateWebSearchInstanceUrl(engine: WebSearchEngine, rawUrl: String): String? =
    when (engine) {
        WebSearchEngine.SEARXNG -> validateHttpUrl(rawUrl, "SearXNG 实例地址")
        WebSearchEngine.ZHIPU,
        WebSearchEngine.BRAVE,
        WebSearchEngine.EXA,
        WebSearchEngine.DEEPSEEK,
        -> validateOptionalHttpUrl(rawUrl, "搜索引擎实例地址")
    }

@Serializable
data class WebSearchSettings(val services: List<WebSearchService> = emptyList()) {
    val available: List<WebSearchService> get() = services.filter { it.available }
}

@Serializable
data class WebSearchHit(val title: String, val url: String, val snippet: String = "", val publishedAt: String? = null)

@Serializable
data class WebSearchQueryResult(val query: String, val results: List<WebSearchHit> = emptyList(), val error: String? = null)
