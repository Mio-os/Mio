package com.mine.mio.feature.chat.message

import android.content.ClipData
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuData
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.parts.richtext.wholeMarkdownSelectionText

internal val LocalNativeSelectionContainerColors = compositionLocalOf<TextSelectionColors?> { null }

@Composable
internal fun NativeMessageSelection(
    state: MessageInteractionState?,
    messageBubbleVisible: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (state == null) {
        content()
        return
    }
    val selecting by remember(state) {
        derivedStateOf { state.active is MessageInteraction.Selecting }
    }
    // Single screen-wide movableContentOf lets idle scrolling skip SelectionContainer completely
    // while moving the live LazyColumn + expanded folds cleanly into/out of SelectionContainer on demand.
    val currentContent by rememberUpdatedState(content)
    val body = remember { movableContentOf { currentContent() } }
    if (!selecting) {
        CompositionLocalProvider(
            LocalSelectionContainerActive provides false,
            LocalNativeSelectionContainerColors provides null,
        ) {
            body()
        }
        return
    }
    val clipboard = LocalClipboard.current
    val toolbar = LocalTextContextMenuToolbarProvider.current
    val dropdown = LocalTextContextMenuDropdownProvider.current
    val allLabel = stringResource(android.R.string.selectAll)
    val adapter = remember(clipboard, toolbar, dropdown, state, allLabel) {
        NativeMessageSelectionAdapter(clipboard, toolbar, dropdown, state, allLabel)
    }
    val engine = LocalSurfaceEngine.current
    val selectingUserMessage = (state.active as? MessageInteraction.Selecting)?.message?.role == ChatRole.User
    val originalSelectionColors = LocalTextSelectionColors.current
    val containerSelectionColors = if (selectingUserMessage && messageBubbleVisible && engine.userBubbleUsesPrimaryFill) {
        engine.userBubbleTextSelectionColors(surfaceVisible = true)
    } else {
        originalSelectionColors
    }
    CompositionLocalProvider(
        LocalClipboard provides adapter.clipboard,
        LocalTextContextMenuToolbarProvider provides adapter.toolbar,
        LocalTextContextMenuDropdownProvider provides adapter.dropdown,
        LocalTextSelectionColors provides containerSelectionColors,
    ) {
        SelectionContainer(state = state.selection) {
            CompositionLocalProvider(
                LocalClipboard provides clipboard,
                LocalTextContextMenuToolbarProvider provides toolbar,
                LocalTextContextMenuDropdownProvider provides dropdown,
                LocalTextSelectionColors provides originalSelectionColors,
                LocalSelectionContainerActive provides true,
                LocalNativeSelectionContainerColors provides containerSelectionColors,
            ) {
                body()
            }
        }
    }
}

internal class NativeMessageSelectionAdapter(
    original: Clipboard,
    toolbar: TextContextMenuProvider?,
    dropdown: TextContextMenuProvider?,
    private val state: MessageInteractionState,
    private val allLabel: String,
) {
    val toolbar = wrap(toolbar)
    val dropdown = wrap(dropdown)
    val clipboard = object : Clipboard by original {
        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            val owner = state.active as? MessageInteraction.Selecting
            val replacement = if (clipEntry != null && owner != null && owner.isWhole(state.selection)) {
                ClipEntry(ClipData.newPlainText(clipEntry.clipData.description.label, wholeMarkdownSelectionText(owner.body)))
            } else clipEntry
            original.setClipEntry(replacement)
        }
    }

    private fun wrap(platform: TextContextMenuProvider?): TextContextMenuProvider? = platform?.let {
        object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                platform.showTextContextMenu(object : TextContextMenuDataProvider by dataProvider {
                    override fun data(): TextContextMenuData {
                        val data = dataProvider.data()
                        val owner = state.active as? MessageInteraction.Selecting ?: return data
                        if (state.selection.selectedTexts.isEmpty()) return TextContextMenuData.Empty
                        return adaptSelectAll(data, owner.isWhole(state.selection), allLabel) {
                            if (state.active === owner) owner.selectAll(state.selection)
                        }
                    }
                })
            }
        }
    }
}

internal fun adaptSelectAll(
    data: TextContextMenuData,
    whole: Boolean,
    label: String,
    selectAll: () -> Unit,
): TextContextMenuData {
    val original = data.components.find { it.key === TextContextMenuKeys.SelectAllKey } as? TextContextMenuItem
    val components = data.components.filterNot { it.key === TextContextMenuKeys.SelectAllKey }.toMutableList()
    if (!whole) {
        val index = data.components.indexOfFirst { it === original }.takeIf { it >= 0 }
            ?: (components.indexOfLast { it.key === TextContextMenuKeys.CopyKey } + 1)
        components.add(index, TextContextMenuItem(TextContextMenuKeys.SelectAllKey, original?.label ?: label, original?.leadingIcon ?: 0) {
            selectAll()
        })
    }
    return TextContextMenuData(components)
}
