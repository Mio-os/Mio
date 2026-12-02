package com.mine.mio.core.contentui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.mine.mio.core.contentui.document.DocumentBlock
import dev.chrisbanes.haze.HazeState

/** Resource and navigation choices are supplied by the display host, never by the compiler. */
interface ContentComponents {
    @Composable
    fun CodeFence(block: DocumentBlock.CodeFence, hazeState: HazeState?, source: MarkdownCodeSource?) {
        MarkdownCodeBlock(source ?: markdownCodeSource(block), hazeState = hazeState)
    }

    @Composable
    fun Image(source: String, hazeState: HazeState?) {
        MarkdownImageBlock(source, hazeState = hazeState)
    }
}

val LocalContentComponents = compositionLocalOf<ContentComponents> { object : ContentComponents {} }

/** Hosts own reading intent and saved expansion scopes; content owns the actual controls. */
interface ContentInteraction {
    @Composable
    fun expansion(defaultOpen: Boolean): MutableState<Boolean> = rememberSaveable { mutableStateOf(defaultOpen) }

    @Composable
    fun onExpand(): () -> Unit = {}

    @Composable
    fun ReadingEntry() = Unit
}

val LocalContentInteraction = compositionLocalOf<ContentInteraction> { object : ContentInteraction {} }
