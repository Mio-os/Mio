package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.ui.text.AnnotatedString

internal class RenderedParagraph(
    val text: AnnotatedString,
    val inlineContents: Map<String, InlineTextContent>,
    val hasInlineMath: Boolean,
)
