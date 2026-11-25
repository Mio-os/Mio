package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.documentSelectionText
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Clipboard representation of the display document, backed directly by AST-first ChatDocument (zero DOM). */
internal suspend fun wholeMarkdownSelectionText(body: MessageSelectionBody): String = withContext(Dispatchers.Default) {
    body.canonicalText?.let { return@withContext it }
    if (!body.markdownEnabled) return@withContext body.parts.joinToString("\n")
    val options = DisplayOptions(markdownEnabled = true, latexEnabled = body.latexEnabled, htmlEnabled = body.htmlEnabled)
    val out = ArrayList<String>(body.parts.size)
    body.parts.forEachIndexed { idx, source ->
        val doc = ChatPresentationProjector.Shared.prepareDocument(
            id = DocumentId(sessionId = "", messageId = "sel", partKey = PartKey.Body(idx)),
            s1Source = source,
            options = options,
        )
        val text = documentSelectionText(doc)
        if (text.isNotEmpty()) out += text
    }
    out.joinToString("\n")
}
