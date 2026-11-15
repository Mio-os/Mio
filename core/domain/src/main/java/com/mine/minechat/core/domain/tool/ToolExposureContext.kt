package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.currentCoroutineContext
import com.mine.minechat.core.model.WebSearchEngine
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

class ToolExposureContext(
    val excludedNames: Set<String>,
    val webSearchEngine: WebSearchEngine? = null,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ToolExposureContext>
}

suspend fun excludedToolNames(): Set<String> = currentCoroutineContext()[ToolExposureContext]?.excludedNames.orEmpty()

suspend fun selectedWebSearchEngine(): WebSearchEngine? = currentCoroutineContext()[ToolExposureContext]?.webSearchEngine

const val WEB_SEARCH_ENGINE_PREFIX = "web_search_engine:"
const val DEFAULT_WEB_SEARCH_ENGINE_GROUP = WEB_SEARCH_ENGINE_PREFIX + "default"

fun webSearchEngineGroup(engine: WebSearchEngine): String = WEB_SEARCH_ENGINE_PREFIX + engine.name

fun Collection<String>.configuredWebSearchEngine(): WebSearchEngine? =
    lastOrNull { it.startsWith(WEB_SEARCH_ENGINE_PREFIX) }?.removePrefix(WEB_SEARCH_ENGINE_PREFIX)?.let { name ->
        WebSearchEngine.entries.firstOrNull { it.name == name }
    }

fun List<String>.withToolGroup(group: String, enabled: Boolean): List<String> = when {
    !enabled -> this - group
    group.startsWith(WEB_SEARCH_ENGINE_PREFIX) -> filterNot { it.startsWith(WEB_SEARCH_ENGINE_PREFIX) } + group
    group in this -> this
    else -> this + group
}
