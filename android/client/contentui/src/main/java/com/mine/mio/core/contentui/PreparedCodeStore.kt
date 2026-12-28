package com.mine.mio.core.contentui

private const val PreparedCodeBytes = 8 * 1024 * 1024
private const val PreparedCodeEntries = 128

/** Only code preparation owns this cache. Remounts reuse a readable document, never SavedState. */
internal class PreparedCodeStore(
    private val maxBytes: Int = PreparedCodeBytes,
    private val maxEntries: Int = PreparedCodeEntries,
) {
    internal val store = com.mine.mio.core.model.cache.WeightedLruCache<String, PreparedCode>(maxEntries, maxBytes.toLong()) { _, code -> weight(code) }

    fun get(source: String): PreparedCode? = store.get(source)

    fun put(code: PreparedCode) = store.put(code.source, code)

    fun trimToFraction(fraction: Float) = store.trimToFraction(fraction)

    fun clear() = store.clear()

    private fun weight(code: PreparedCode): Long =
        2L * (code.source.length.toLong() + if (code.text === code.source) 0L else code.text.length.toLong())
}

/** JSON formatting is independent of streaming repair mode; exact source equality is sufficient. */
object JsonContentCompiler : ContentCompiler<PreparedCode> {
    private val prepared = PreparedCodeStore()
    private val preparation = SharedPreparation(prepared.store)
    override fun cached(request: ContentRequest): PreparedCode? = prepared.get(request.input.text) ?:
        PreparedCodeOwners.get(request, this)?.also { if (request.input.sourceFinished) prepared.put(it) }
    override suspend fun prepare(request: ContentRequest): PreparedCode = cached(request) ?: (
        if (request.input.sourceFinished) preparation.get(request.input.text) { prepareJson(request.input.text) }
        else prepareJson(request.input.text)
    ).also { PreparedCodeOwners.put(request, this, it) }

    internal fun trimToFraction(fraction: Float) = prepared.trimToFraction(fraction)

    internal fun clear() = prepared.clear()
}
