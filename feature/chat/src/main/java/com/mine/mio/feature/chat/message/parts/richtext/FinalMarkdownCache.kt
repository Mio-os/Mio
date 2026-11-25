package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.parts.withInlineSearchCitations
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import com.mine.mio.feature.chat.message.transformPartsCached
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Cold/history preparation shares the same immutable semantic cache as the visible timeline. */
internal class FinalMarkdownCache {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val displayBySession = ConcurrentHashMap<String, MarkdownDisplayInputs>()
    private val prepareDispatcher = Dispatchers.Default.limitedParallelism(2)

    fun show(session: String, inputs: MarkdownDisplayInputs) {
        displayBySession[session] = inputs
    }

    fun hide(session: String, inputs: MarkdownDisplayInputs) {
        displayBySession.remove(session, inputs)
    }

    suspend fun warm(session: String, messages: List<ChatMessage>, depths: (Int) -> Int) {
        val inputs = displayBySession[session] ?: return
        messages.forEachIndexed { index, message -> prepare(session, message, depths(index), inputs) }
    }

    suspend fun warmWith(
        session: String,
        messages: List<ChatMessage>,
        indices: Iterable<Int>,
        inputs: MarkdownDisplayInputs,
        newerCount: Int = 0,
    ) {
        for (index in indices) {
            val message = messages.getOrNull(index) ?: continue
            prepare(session, message, messages.lastIndex - index + newerCount, inputs)
        }
    }

    fun complete(session: String, replyId: String, parts: List<ChatMessagePart>, latex: Boolean, html: Boolean = false) {
        scope.launch {
            val inputs = displayBySession[session] ?: MarkdownDisplayInputs(latex, null, null, html = html)
            prepare(session, ChatMessage(replyId, ChatRole.Assistant, parts), depth = 0, inputs = inputs)
        }
    }

    suspend fun prepare(
        session: String,
        message: ChatMessage,
        depth: Int,
        inputs: MarkdownDisplayInputs,
    ): PreparedMarkdown = withContext(prepareDispatcher) {
        val skin = inputs.skin
        val transformed = if (skin == null || skin.scripts.isEmpty()) null else transformPartsCached(
            message.role, message.parts, depth, skin.scripts, skin.scriptsStamp, inputs.macroStamp,
            inputs.macro, includeThinking = true,
        )
        val skinned = transformed?.parts ?: message.parts
        if (transformed != null) {
            skin?.recordSettled(message.id, message.role, depth, inputs.macroStamp, message.parts, transformed.fresh)
        }
        val displayed = if (message.role == ChatRole.Assistant) skinned.withInlineSearchCitations() else skinned
        val documents = buildMap {
            for ((index, entry) in PartKeyMapper.map(message.parts).withIndex()) {
                val key = entry.first
                val part = displayed[index]
                val text = part.markdownSource()?.takeIf(String::isNotBlank) ?: continue
                put(key, ChatPresentationProjector.Shared.prepareDocument(
                    DocumentId(session, message.id, key), text, inputs.options,
                ))
            }
        }
        PreparedMarkdown(message, displayed, documents, depth, inputs)
    }
}

internal fun ChatMessagePart.markdownSource(): String? = when (this) {
    is ChatMessagePart.Text -> content
    is ChatMessagePart.Summary -> content
    else -> null
}
