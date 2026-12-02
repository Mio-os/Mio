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
    // 优先使用跨落库去空白分片不变的 LocalContentDocumentKey 作为交付所有者键，防数组下标前移重置打字基线。
    val ownerKey: Any? = LocalContentDocumentKey.current ?: LocalReadPart.current
    ContentDelivery(text, ownerKey, foreground, entry, entry?.isCurrent == true,
        baseline, paceRecovery, recoveryHasSpace, render)
}
