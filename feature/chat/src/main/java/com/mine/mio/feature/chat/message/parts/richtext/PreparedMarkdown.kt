package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.DisplaySkinHandle
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.PartKey

internal data class MarkdownDisplayInputs(
    val latex: Boolean,
    val skin: DisplaySkinHandle?,
    val macro: DisplayMacroEvaluator?,
    val macroStamp: String = macro?.contextStamp.orEmpty(),
    val html: Boolean = false,
) {
    val options: DisplayOptions get() = DisplayOptions(markdownEnabled = true, latexEnabled = latex, htmlEnabled = html)

    fun sameRenderKey(other: MarkdownDisplayInputs): Boolean {
        if (latex != other.latex || html != other.html) return false
        val stamp = skin?.takeIf { it.scripts.isNotEmpty() }?.scriptsStamp
        val otherStamp = other.skin?.takeIf { it.scripts.isNotEmpty() }?.scriptsStamp
        return stamp == otherStamp && (stamp == null || macroStamp == other.macroStamp)
    }
}

/** The prepared page owns these documents even after the shared semantic LRU evicts them. */
internal class PreparedMarkdown(
    val message: ChatMessage,
    val parts: List<ChatMessagePart>,
    val documents: Map<PartKey, ChatDocument>,
    val depth: Int,
    private val inputs: MarkdownDisplayInputs,
) {
    fun matches(current: ChatMessage, currentDepth: Int, display: MarkdownDisplayInputs): Boolean =
        message.id == current.id && message.role == current.role && message.parts == current.parts &&
            inputs.sameRenderKey(display) && (inputs.skin?.scripts.isNullOrEmpty() || depth == currentDepth)
}
