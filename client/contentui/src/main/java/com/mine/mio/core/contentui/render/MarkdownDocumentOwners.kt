package com.mine.mio.core.contentui.render

import com.mine.mio.core.model.cache.WeightedLruCache

/** Readable draft and incremental compiler survive a lazy-item remount. Active readers own their value. */
internal object MarkdownDocumentOwners {
    private data class Key(val document: String, val latex: Boolean)
    private val owners = WeightedLruCache<Key, MarkdownContentCompiler>(128, 24L * 1024 * 1024) { key, value ->
        key.document.length * 2L + value.retainedBytes
    }

    @Synchronized
    fun get(document: String, latex: Boolean): MarkdownContentCompiler {
        val key = Key(document, latex)
        return owners.get(key) ?: MarkdownContentCompiler(latex).also { owner ->
            owner.onPrepared = { owners.put(key, owner) }
            owners.put(key, owner)
        }
    }

    @Synchronized
    fun prepareTerminalIfCurrent(document: String, content: String, latex: Boolean): MarkdownArtifact? =
        owners.get(Key(document, latex))?.prepareTerminalIfCurrent(content, latex)

    @Synchronized
    internal fun trimToFraction(fraction: Float) = owners.trimToFraction(fraction)

    @Synchronized
    internal fun clear() = owners.clear()

    internal fun clearForTest() = clear()
}
