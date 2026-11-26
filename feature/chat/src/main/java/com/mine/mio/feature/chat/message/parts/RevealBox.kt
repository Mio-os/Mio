package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.Composable
import com.mine.mio.core.contentui.component.ContentReveal

/** Chat owns the expansion transaction; the shared container owns only animated geometry. */
@Composable
internal fun RevealBox(
    visible: Boolean,
    releaseWhenClosed: Boolean = false,
    expansion: ManualExpansion? = null,
    content: @Composable () -> Unit,
) {
    ContentReveal(visible, releaseWhenClosed, expansion?.readiness,
        onMeasured = { natural, displayed, settled -> expansion?.measured(natural, displayed, settled) },
        onCancel = { expansion?.cancel() }, onHidden = { expansion?.hidden() }, content = content)
}
