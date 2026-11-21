package com.mine.minechat.feature.chat.message.parts.richtext

import com.mine.minechat.feature.chat.message.ReadPart

// One slot per mounted stream body. Only final preparation can promote its current parse.
internal class PresentedStreamArtifact(private val latex: Boolean) {
    private var text: String? = null
    private var artifact: MarkdownArtifact? = null

    @Synchronized
    fun get(content: String): MarkdownArtifact? = artifact.takeIf { text == content }

    @Synchronized
    fun set(content: String, parsed: MarkdownArtifact) {
        text = content
        artifact = parsed
    }

    fun mount(part: ReadPart) {
        synchronized(mounted) { mounted.getOrPut(part) { mutableListOf() }.add(this) }
    }

    fun unmount(part: ReadPart) {
        synchronized(mounted) {
            val slots = mounted.getValue(part)
            slots.remove(this)
            if (slots.isEmpty()) mounted.remove(part)
        }
    }

    companion object {
        // A chat page and a result dialog can both display the same part.
        private val mounted = mutableMapOf<ReadPart, MutableList<PresentedStreamArtifact>>()

        fun forFinal(message: String, partIndex: Int, content: String, latex: Boolean): MarkdownArtifact? =
            synchronized(mounted) {
                mounted[ReadPart(message, partIndex)]?.firstNotNullOfOrNull { slot ->
                    if (slot.latex == latex) slot.get(content) else null
                }
            }
    }
}
