package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.feature.chat.message.document.DocumentId

/** A missing semantic source is loading, never a readable empty document. A canonical
 * empty document is already in deliveredIds and retains its ordinary empty semantics. */
internal fun semanticLoadingRows(
    rows: List<ChatRow>, sourceIds: Set<DocumentId>, deliveredIds: Set<DocumentId>, sessionId: String,
): List<ChatRow> = rows.map { row ->
    val id = DocumentId(sessionId, row.key.messageId, row.key.partKey)
    if (id in sourceIds && id !in deliveredIds && row.payload is RowPayload.PlainTextPayload) {
        row.copy(contentType = RowContentType.GENERATING_INDICATOR, payload = RowPayload.ChromePayload("loading"))
    } else row
}
