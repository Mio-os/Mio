package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.Composable
import com.mine.mio.core.contentui.component.ContentReveal

@Composable
internal fun RevealBox(
    visible: Boolean,
    releaseWhenClosed: Boolean = false,
    content: @Composable () -> Unit,
) {
    ContentReveal(visible = visible, releaseWhenClosed = releaseWhenClosed, content = content)
}
