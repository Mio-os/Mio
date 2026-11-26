package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.mio.core.contentui.delivery.ContentDelivery
import com.mine.mio.core.contentui.delivery.LiveTextBaseline

/** Page policies select live/snapshot origin; shared delivery owns cursor and size motion. */
@Composable
internal fun LiveTextSource(
    text: String,
    baseline: LiveTextBaseline? = null,
    paceRecovery: Boolean = false,
    recoveryHasSpace: () -> Boolean = { true },
    render: @Composable (String, Modifier) -> Unit,
) {
    val entry = LocalStreamBlockEntry.current
    val foreground = if (com.mine.mio.core.designsystem.component.LocalNavForeground.current) {
        LocalStreamForeground.current?.value
    } else null
    ContentDelivery(text, LocalReadPart.current, foreground, entry, entry?.isCurrent == true,
        baseline, paceRecovery, recoveryHasSpace, render)
}
