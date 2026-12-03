package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import com.mine.mio.core.contentui.delivery.LocalTextDelivering
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.message.parts.LocalBubbleDrainTracker
import kotlinx.coroutines.flow.first

internal data class TailChange(val previous: ChatMessage?, val current: ChatMessage, val changed: Boolean)
internal val LocalMainTailId = compositionLocalOf<String?> { null }
internal val LocalPendingTail = compositionLocalOf { false }
internal val LocalTailChange = compositionLocalOf<TailChange?> { null }

@Composable
internal fun rememberTailChange(session: String?, tail: ChatMessage?): TailChange? {
    val seen = remember(session) { LastPresentedTail(tail) }
    val change = remember(session, tail) { tail?.let { TailChange(seen.message, it, seen.message !== it) } }
    SideEffect { seen.message = tail }
    return change
}

private class LastPresentedTail(var message: ChatMessage?)

/** The return checkpoint owns source classification; ordinary and recovery text share one writer. */
@Composable
internal fun ReadTailText(text: String, render: @Composable (String, Modifier) -> Unit) {
    val part = LocalReadPart.current
    val recovery = LocalHomeTextRecovery.current
    val raw = LocalTailChange.current?.current
    val source = raw?.takeIf { it.id == part?.message } ?: part?.let { recovery?.source(it.message) }
    val placement = LocalStreamTailPlacement.current
    val delivery = remember(part, recovery) {
        if (part != null && recovery?.includes(part) == true) recovery.begin() else null
    }
    DisposableEffect(delivery) { onDispose { delivery?.release() } }
    if (delivery != null && part != null && recovery?.targetReached(part, source) == true) delivery.target(text)
    // This source event waits for the captured target's actual parsed and placed delivery.
    LaunchedEffect(recovery, raw, placement) {
        if (recovery != null && raw != null && !recovery.pending(raw) && !recovery.contains(raw)) {
            snapshotFlow { recovery.ready }.first { it }
            placement?.liveSource()
        }
    }
    val body = remember(LocalContentDocumentKey.current ?: part) { RecoveryBodyPosition() }
    val positions = LocalReadPositions.current
    val before = part?.let { recovery?.initialPart(it) }
    val current = part?.let { source?.parts?.getOrNull(it.part) }
    val paceRecovery = delivery?.pending == true && recovery?.delayed == true && current != before
    CompositionLocalProvider(LocalRecoveryTextDelivery provides delivery) {
        LiveTextSource(text, paceRecovery = paceRecovery, recoveryHasSpace = {
            placement == null || body.hasSpace(positions?.viewport, placement)
        }) { shown, motion ->
            val delivering = LocalTextDelivering.current
            val drainTracker = LocalBubbleDrainTracker.current
            if (delivering && drainTracker != null) {
                DisposableEffect(drainTracker) {
                    val lease = drainTracker.acquire()
                    onDispose { lease.close() }
                }
            }
            val measured = if (delivery == null) motion else Modifier.onGloballyPositioned {
                body.coordinates = it
                delivery.placed(it.size.height)
            }.then(motion).onSizeChanged { delivery.natural(it.height) }
            render(shown, measured)
        }
    }
}

private class RecoveryBodyPosition {
    var coordinates: LayoutCoordinates? = null
    fun hasSpace(viewport: LayoutCoordinates?, placement: StreamTailPlacement): Boolean {
        val body = coordinates
        if (viewport?.isAttached != true || body?.isAttached != true) return placement.hasSpace
        val bottom = viewport.localPositionOf(body, Offset(0f, body.size.height.toFloat())).y
        return bottom < viewport.size.height - placement.bottomPadding
    }
}
