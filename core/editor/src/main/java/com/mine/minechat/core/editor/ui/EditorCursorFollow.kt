package com.mine.minechat.core.editor.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.TextFieldValue

// 分块可能高于整个视口：只请求真实排版中的光标行，不请求整块可见。
// 跟随由焦点、选区、排版和 IME 高度驱动；普通手动滚动不触发吸回。
@Composable
internal fun editorCursorFollow(value: TextFieldValue, layout: TextLayoutResult?): Modifier {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(focused, value.selection, layout, imeBottom) {
        if (!focused || layout == null) return@LaunchedEffect
        // 等键盘 inset 被 SettingsPage 消费，使用收缩后的列表视口。
        withFrameNanos { }
        val offset = value.selection.end.coerceIn(0, layout.layoutInput.text.length)
        requester.bringIntoView(layout.getCursorRect(offset))
    }
    return Modifier.onFocusChanged { focused = it.isFocused }.bringIntoViewRequester(requester)
}
