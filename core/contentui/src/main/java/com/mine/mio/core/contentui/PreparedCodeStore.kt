package com.mine.mio.core.contentui

private const val PreparedCodeBytes = 8 * 1024 * 1024
private const val PreparedCodeEntries = 128

/** Only code preparation owns this cache. Remounts reuse a readable document, never SavedState. */
internal class PreparedCodeStore(
    private val maxBytes: Int = PreparedCodeBytes,
    private val maxEntries: Int = PreparedCodeEntries,
) {
    private val entries = LinkedHashMap<String, PreparedCode>(16, 0.75f, true)
    private var bytes = 0L

    @Synchronized fun get(source: String): PreparedCode? = entries[source]

    @Synchronized fun put(code: PreparedCode) {
        entries.remove(code.source)?.let { bytes -= weight(it) }
        val weight = weight(code)
        if (weight > maxBytes) return
        entries[code.source] = code
        bytes += weight
        val oldest = entries.iterator()
        while ((bytes > maxBytes || entries.size > maxEntries) && oldest.hasNext()) {
            bytes -= weight(oldest.next().value)
            oldest.remove()
        }
    }

    private fun weight(code: PreparedCode): Long =
        2L * (code.source.length.toLong() + if (code.text === code.source) 0L else code.text.length.toLong())
}

/** JSON formatting is independent of streaming repair mode; exact source equality is sufficient. */
object JsonContentCompiler : ContentCompiler<PreparedCode> {
    private val prepared = PreparedCodeStore()
    override fun cached(request: ContentRequest): PreparedCode? = prepared.get(request.input.text)
    override suspend fun prepare(request: ContentRequest): PreparedCode =
        prepareJson(request.input.text).also(prepared::put)
}
