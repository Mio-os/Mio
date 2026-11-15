package com.mine.minechat.core.model

import kotlinx.serialization.Serializable

const val WEB_SEARCH_NAME = "web_search"

enum class WebSearchEngine(val label: String) {
    ZHIPU("智谱"), BRAVE("Brave"), EXA("Exa"), DEEPSEEK("DeepSeek"), SEARXNG("SearXNG"),
}

@Serializable
data class WebSearchConnection(
    val engine: WebSearchEngine,
    val apiKey: String = "",
    val instanceUrl: String = "",
) {
    val configured: Boolean
        get() = if (engine == WebSearchEngine.SEARXNG) instanceUrl.isNotBlank() else apiKey.isNotBlank()
}

@Serializable
data class WebSearchSettings(
    val defaultEngine: WebSearchEngine? = null,
    val connections: Map<WebSearchEngine, WebSearchConnection> = emptyMap(),
) {
    val active: WebSearchConnection?
        get() = connections[defaultEngine]?.takeIf { it.configured }
}

@Serializable
data class WebSearchHit(val title: String, val url: String, val snippet: String, val publishedAt: String? = null)

@Serializable
data class WebSearchQueryResult(val query: String, val results: List<WebSearchHit> = emptyList(), val error: String? = null)
