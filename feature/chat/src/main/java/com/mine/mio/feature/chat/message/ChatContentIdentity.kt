package com.mine.mio.feature.chat.message

import androidx.compose.runtime.compositionLocalOf
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.core.model.ChatMessagePart

internal val LocalContentDocumentKey = compositionLocalOf<String?> { null }

internal fun contentDocumentKey(message: String, part: PartKey): String = "$message/$part"

internal fun contentDocumentKeys(message: String, parts: List<ChatMessagePart>): List<String> =
    PartKeyMapper.map(parts).map { (key, _) -> contentDocumentKey(message, key) }
