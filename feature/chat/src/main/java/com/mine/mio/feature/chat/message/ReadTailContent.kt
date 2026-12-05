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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import com.mine.mio.core.model.ChatMessage
import kotlinx.coroutines.flow.first

internal data class TailChange(val previous: ChatMessage?, val current: ChatMessage, val changed: Boolean)
internal val LocalMainTailId = compositionLocalOf<String?> { null }
internal val LocalPendingTail = compositionLocalOf { false }
internal val LocalTailChange = compositionLocalOf<TailChange?> { null }
internal val LocalHomeCatchUpFinish = compositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun rememberTailChange(session: String?, tail: ChatMessage?): TailChange? {
    val seen = remember(session) { LastPresentedTail(tail) }
    val change = remember(session, tail) { tail?.let { TailChange(seen.message, it, seen.message !== it) } }
    SideEffect { seen.message = tail }
    return change
}

private class LastPresentedTail(var message: ChatMessage?)

/** 文本直出：上游 AdaptiveDeltaDepot 负责平滑发货，本层仅承接 Home 返回恢复回执（零本地切字延迟、零高度弹簧）。 */
@Composable
internal fun ReadTailText(text: String, render: @Composable (String, Modifier) -> Unit) {
    val recovery = LocalHomeTextRecovery.current
    if (recovery == null) {
        if (LocalRecoveryTextDelivery.current == null) {
            render(text, Modifier)
        } else {
            CompositionLocalProvider(LocalRecoveryTextDelivery provides null) {
                render(text, Modifier)
            }
        }
        return
    }
    val part = LocalReadPart.current
    val raw = LocalTailChange.current?.current
    val source = raw?.takeIf { it.id == part?.message } ?: part?.let { recovery.source(it.message) }
    val finishHomeCatchUp = LocalHomeCatchUpFinish.current
    val delivery = remember(part, recovery) {
        if (part != null && recovery.includes(part)) recovery.begin() else null
    }
    DisposableEffect(delivery) { onDispose { delivery?.release() } }
    if (delivery != null && part != null && recovery.targetReached(part, source)) delivery.target(text)
    LaunchedEffect(recovery, raw, finishHomeCatchUp) {
        if (raw != null && !recovery.pending(raw) && !recovery.contains(raw)) {
            snapshotFlow { recovery.ready }.first { it }
            finishHomeCatchUp?.invoke()
        }
    }
    CompositionLocalProvider(LocalRecoveryTextDelivery provides delivery) {
        val measured = if (delivery == null) Modifier else Modifier
            .onGloballyPositioned { delivery.placed(it.size.height) }
            .onSizeChanged { delivery.natural(it.height) }
        render(text, measured)
    }
}
