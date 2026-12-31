package com.mine.mio.feature.chat.message

import android.content.ClipData
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString

internal const val ReasoningSeparator = com.mine.mio.core.contentui.render.ContentSourceSeparator

internal fun selectedMessageText(parts: List<AnnotatedString>): String? {
    if (parts.none { it.isNotEmpty() }) return null
    return reasoningSelectionText(parts) ?: parts.joinToString("\n") { it.text }
}

@Composable
internal fun MessageTextSelection(content: @Composable () -> Unit) {
    val selection = rememberSelectionState()
    MessageSelectionClipboard(selection) {
        CompositionLocalProvider(com.mine.mio.core.contentui.render.LocalContentViewport provides null) {
            SelectionContainer(state = selection, content = content)
        }
    }
}

@Composable
private fun MessageSelectionClipboard(selection: SelectionState, content: @Composable () -> Unit) {
    val clipboard = LocalClipboard.current
    val copy = remember(clipboard, selection) {
        object : Clipboard by clipboard {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                val pieces = selection.selectedTexts
                val repaired = reasoningSelectionText(pieces)
                val data = clipEntry?.clipData
                val replacement = if (repaired != null && data?.itemCount == 1 &&
                    data.getItemAt(0).text?.toString() == pieces.joinToString("\n") { it.text }
                ) {
                    ClipEntry(ClipData.newPlainText(data.description.label, repaired))
                } else clipEntry
                clipboard.setClipEntry(replacement)
            }
        }
    }
    CompositionLocalProvider(LocalClipboard provides copy, content = content)
}

// SelectionContainer inserts an LF between selectables. Recover the source separator
// only at boundaries introduced by the reasoning layout.
internal fun reasoningSelectionText(parts: List<AnnotatedString>): String? {
    val separators = parts.drop(1).map { text ->
        text.getStringAnnotations(ReasoningSeparator, 0, text.length).firstOrNull()?.item
    }
    if (separators.none { it != null }) return null
    return buildString {
        append(parts.first().text)
        separators.forEachIndexed { index, separator ->
            append(separator ?: "\n")
            append(parts[index + 1].text)
        }
    }
}
