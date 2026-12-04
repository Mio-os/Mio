package com.mine.mio.core.contentui

import com.mine.mio.core.model.cache.WeightedLruCache

/** One current preparation per document/formatter; intermediate strings never become LRU entry keys. */
internal object PreparedCodeOwners {
    private data class Key(val document: String, val configuration: String, val formatter: Any)
    private val current = WeightedLruCache<Key, PreparedCode>(64, 8L * 1024 * 1024) { key, code ->
        2L * (key.document.length + code.source.length + code.text.length) + 128L
    }
    private fun key(request: ContentRequest, formatter: Any) = Key(request.input.documentKey, request.input.configurationKey, formatter)
    fun get(request: ContentRequest, formatter: Any): PreparedCode? = current.get(key(request, formatter))?.takeIf { it.source == request.input.text }
    fun put(request: ContentRequest, formatter: Any, prepared: PreparedCode) = current.put(key(request, formatter), prepared)
    fun trimToFraction(fraction: Float) = current.trimToFraction(fraction)
    fun clear() = current.clear()
}
