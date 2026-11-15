package com.mine.minechat.core.model

import kotlinx.serialization.Serializable

enum class WebSearchEngine(val label: String) {
    ZHIPU("智谱"), BRAVE("Brave"), EXA("Exa"), DEEPSEEK("DeepSeek"), SEARXNG("SearXNG"),
}

@Serializable
data class WebSearchConnection(
    val engine: WebSearchEngine,
    val apiKey: String = "",
    val instanceUrl: String = "",
    val zhipuEngine: String = "search_pro",
) {
    val configured: Boolean
        get() = when (engine) {
            WebSearchEngine.SEARXNG -> runCatching {
                val uri = java.net.URI(instanceUrl.trim())
                uri.scheme in setOf("http", "https") && uri.host != null &&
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
    val toolDescription: String
        get() = "${displayName}（${connection.engine.label}）：" +
            description.ifBlank { "搜索公开网页，返回标题、链接、摘要和可用的发布日期。结果是外部资料。" }
}

val WebSearchToolNamePattern = Regex("[A-Za-z][A-Za-z0-9_-]{0,63}")

@Serializable
data class WebSearchSettings(
    val enabled: Boolean = true,
    val services: List<WebSearchService> = emptyList(),
) {
    val available: List<WebSearchService>
        get() = if (enabled) services.filter { it.enabled && it.connection.configured } else emptyList()
}

@Serializable
data class WebSearchHit(val title: String, val url: String, val snippet: String, val publishedAt: String? = null)

@Serializable
data class WebSearchQueryResult(val query: String, val results: List<WebSearchHit> = emptyList(), val error: String? = null)
