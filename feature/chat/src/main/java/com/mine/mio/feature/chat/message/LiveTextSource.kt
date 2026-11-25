package com.mine.mio.feature.chat.message

import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.LocalFinishingReply
import com.mine.mio.feature.chat.message.presentation.LocalPresentationSourceKey
import com.mine.mio.feature.chat.message.presentation.LocalTextPresentation
import com.mine.mio.feature.chat.message.presentation.rememberTextPresentation
import com.mine.mio.feature.chat.message.document.CompletionMode

/** Thin layout adapter; source identity, reveal budget and terminal mode have one owner. */
@Composable
internal fun LiveTextSource(
    text: String,
    paceRecovery: Boolean = false,
    recoveryHasSpace: () -> Boolean = { true },
    render: @Composable (String, Modifier) -> Unit,
) {
    val part = LocalReadPart.current
    val privateSource = remember { Any() }
    val key = LocalPresentationSourceKey.current ?: part ?: privateSource
    val foreground = if (LocalNavForeground.current) LocalStreamForeground.current?.value else null
    val entry = LocalStreamBlockEntry.current
    val state = rememberTextPresentation(
        fullSource = text,
        networkTerminal = !LocalBodyStreaming.current || LocalFinishingReply.current,
        sourceKey = key,
        foreground = foreground,
        liveAppend = entry?.isCurrent == true || paceRecovery,
        paceRecovery = paceRecovery,
        recoveryHasSpace = recoveryHasSpace,
    )
    val presented = state.current
    val motion = if (presented.animating) Modifier.animateContentSize() else Modifier
    CompositionLocalProvider(
        LocalTextPresentation provides presented,
        LocalBodyStreaming provides (presented.payloadStamp.completionMode == CompletionMode.STREAMING_REPAIR),
    ) {
        render(presented.releasedText, motion.onGloballyPositioned { state.markPlaced() })
    }
}
