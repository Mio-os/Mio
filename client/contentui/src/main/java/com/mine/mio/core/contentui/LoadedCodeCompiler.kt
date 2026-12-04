package com.mine.mio.core.contentui

import com.mine.mio.core.model.cache.WeightedLruCache

private data class LoadedCodeKey(val document: String, val loader: Any, val source: String)
private val loadedCodes = WeightedLruCache<LoadedCodeKey, PreparedCode>(128, 8L * 1024 * 1024) { key, code ->
    2L * (key.source.length + code.text.length)
}
private val loadedPreparation = SharedPreparation(loadedCodes)

/** A caller's formatter identity belongs in the key: two formatters need not produce the same JSON. */
class LoadedCodeCompiler(private val load: suspend (String) -> String) : ContentCompiler<PreparedCode> {
    private fun key(request: ContentRequest) = LoadedCodeKey(request.input.documentKey, load, request.input.text)
    override fun cached(request: ContentRequest): PreparedCode? = loadedCodes.get(key(request)) ?:
        PreparedCodeOwners.get(request, load)?.also { if (request.input.sourceFinished) loadedCodes.put(key(request), it) }
    override suspend fun prepare(request: ContentRequest): PreparedCode {
        suspend fun build() = PreparedCode(request.input.text, load(request.input.text), "json")
        return cached(request) ?: (if (request.input.sourceFinished) loadedPreparation.get(key(request)) { build() } else build())
            .also { PreparedCodeOwners.put(request, load, it) }
    }
}

internal fun trimLoadedCodesToFraction(fraction: Float) = loadedCodes.trimToFraction(fraction)
internal fun clearLoadedCodes() = loadedCodes.clear()
