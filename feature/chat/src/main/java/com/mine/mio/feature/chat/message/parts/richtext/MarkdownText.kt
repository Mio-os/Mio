package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.LocalReadPart
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.inlineSelectionText
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.LocalFinishingReply
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import com.mine.mio.feature.chat.message.presentation.LocalTextPresentation
import dev.chrisbanes.haze.HazeState

internal val LocalBodyFonts = compositionLocalOf { CustomTextFonts.System }
internal val LocalChatProjector = staticCompositionLocalOf { ChatPresentationProjector.Shared }
internal val MarkdownBlockGap = 12.dp
private val MarkdownLoadingHeight = 20.dp
private val MarkdownLoadingIndicator = 16.dp

// Every Markdown surface consumes the same immutable AST document. The timeline
// supplies its committed document; independent surfaces use the shared projector.
@Composable
fun MarkdownText(
    content: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    hazeState: HazeState? = null,
    markdownEnabled: Boolean = true,
    latexEnabled: Boolean = true,
    htmlEnabled: Boolean = false,
) {
    val canonical = LocalCanonicalSelectionDocument.current
    val presentation = LocalTextPresentation.current?.takeIf { it.releasedText == content }
    val streaming = presentation?.let { it.payloadStamp.completionMode == CompletionMode.STREAMING_REPAIR }
        ?: LocalBodyStreaming.current
    val finishing = LocalFinishingReply.current
    ProvideTextStyle(style.copy(color = color)) {
        if (!markdownEnabled) {
            val sourceSpan = canonical?.takeIf { !it.document.options.markdownEnabled && it.document.s1Source == content }
                ?.let { SourceSpan(it.baseOffset, it.baseOffset + content.length) }
            PlainMarkdownText(content, modifier, color, style, TextOverflow.Visible, sourceSpan)
            return@ProvideTextStyle
        }
        val part = LocalReadPart.current
        val supplied = canonical?.document?.takeIf {
            it.s1Source == content && it.options.markdownEnabled && it.options.latexEnabled == latexEnabled &&
                it.options.htmlEnabled == htmlEnabled
        }
        val doc = supplied ?: rememberProjectedDocument(content, latexEnabled, htmlEnabled,
            streaming = streaming && !finishing,
            messageId = part?.message.orEmpty(), partOrdinal = part?.part ?: 0, presentation = presentation)
        if (doc == null) {
            Box(modifier.height(MarkdownLoadingHeight)) {
                CircularProgressIndicator(Modifier.size(MarkdownLoadingIndicator), strokeWidth = 2.dp)
            }
        } else {
            Column(modifier, verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap)) {
                for (block in doc.blocks) key(block.blockId) { DocumentBlockView(block, hazeState) }
            }
        }
    }
}

@Composable
private fun PlainMarkdownText(
    text: String,
    modifier: Modifier,
    color: Color,
    style: TextStyle,
    overflow: TextOverflow,
    sourceSpan: SourceSpan?,
) {
    val fonts = LocalBodyFonts.current
    val styled = if (fonts === CustomTextFonts.System) null else fonts.rememberText(text)
    val selection = if (styled == null) inlineSelectionText(text, sourceSpan) else inlineSelectionText(styled, sourceSpan)
    val annotated = selection?.text ?: styled
    if (annotated == null) Text(text, modifier, color = color, style = style, overflow = overflow)
    else Text(annotated, modifier.then(selection?.modifier ?: Modifier), color = color,
        style = style, overflow = overflow, onTextLayout = selection?.onTextLayout ?: {})
}
