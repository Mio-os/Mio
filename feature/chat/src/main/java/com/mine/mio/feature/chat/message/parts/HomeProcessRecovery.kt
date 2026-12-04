package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.component.ExpansionReadiness
import com.mine.mio.core.contentui.component.LocalExpansionReadiness
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.unit.Constraints
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.LocalHomeTextRecovery
import com.mine.mio.feature.chat.message.LocalReadPart
import com.mine.mio.feature.chat.message.LocalTailChange
import com.mine.mio.feature.chat.message.RecoveryTextDelivery
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/** One recovered process owner. Its existing async children and size owners acknowledge
 * only this checkpoint; a completed scope never enrolls later live updates. */
internal class HomeProcessRecovery(private val delivery: RecoveryTextDelivery) {
    val readiness = ExpansionReadiness()
    private var sourcePlaced = false
    private val placements = Channel<Unit>(Channel.CONFLATED)
    val pending: Boolean get() = delivery.pending
    var sourcePublished = false
    var requestMeasurement: (() -> Unit)? = null

    fun placed(reached: Boolean) {
        if (!pending) return
        sourcePlaced = reached
        placements.trySend(Unit)
    }

    fun motionPlaced() { if (pending) placements.trySend(Unit) }

    suspend fun consumePlacements() = coroutineScope {
        val readyChanges = launch {
            snapshotFlow { readiness.ready }.collect { ready ->
                // A same-height async result still needs its source's real placement receipt.
                if (ready && pending) requestMeasurement?.invoke()
            }
        }
        try {
            for (ignored in placements) {
                yield()
                if (sourcePlaced && readiness.ready) { readiness.seal(); delivery.release(); break }
            }
        } finally { readyChanges.cancel() }
    }

    fun release() { delivery.release() }
}

internal val LocalHomeProcessRecovery = compositionLocalOf<HomeProcessRecovery?> { null }

@Composable
internal fun HomeProcessContent(content: @Composable (Modifier) -> Unit) {
    val recovery = LocalHomeTextRecovery.current
    val part = LocalReadPart.current
    val raw = LocalTailChange.current?.current
    val owner = remember(recovery, part) {
        val source = part?.let { recovery?.targetPart(it) }
        if (recovery?.hasBacklog == true && (source is ChatMessagePart.Thinking || source is ChatMessagePart.Tool)) {
            HomeProcessRecovery(recovery.begin())
        } else null
    }
    DisposableEffect(owner) { onDispose { owner?.release() } }
    LaunchedEffect(owner) { owner?.consumePlacements() }
    val ancestors = LocalExpansionReadiness.current
    val scopes = remember(ancestors, owner) { if (owner == null) ancestors else ancestors + owner.readiness }
    val reached = recovery != null && raw != null && !recovery.pending(raw)
    owner?.sourcePublished = reached
    CompositionLocalProvider(LocalHomeProcessRecovery provides owner, LocalExpansionReadiness provides scopes) {
        content(if (owner == null) Modifier else Modifier.then(HomeProcessPlacement(owner, reached)))
    }
}

internal class HomeProcessMotion(private val owner: HomeProcessRecovery) {
    private val release = owner.readiness.register(ready = false)
    private var natural: Int? = null
    private var targetHeight: Int? = null
    private var shrinking = false
    private var finished = false
    var sourceReady = true
    fun natural(height: Int) { natural = height }
    fun placed(height: Int) {
        if (finished) return
        if (targetHeight == null && owner.sourcePublished && sourceReady) {
            targetHeight = natural
            shrinking = natural?.let { height > it } == true
        }
        val target = targetHeight ?: return
        if (if (shrinking) height <= target else height >= target) {
            finished = true; release?.invoke(); owner.motionPlaced()
        }
    }
    fun dispose() { release?.invoke(); owner.motionPlaced() }
}

// Home 恢复期过程段测量回执（无流式高度弹簧，仅在 Home 返回恢复时登记真实落位尺寸）。
@Composable
internal fun Modifier.homeProcessReceipt(sourceReady: Boolean = true): Modifier {
    val owner = LocalHomeProcessRecovery.current ?: return this
    val receipt = remember(owner) { owner.takeIf { it.pending }?.let(::HomeProcessMotion) } ?: return this
    receipt.sourceReady = sourceReady
    DisposableEffect(receipt) { onDispose { receipt.dispose() } }
    return onGloballyPositioned { receipt.placed(it.size.height) }
        .onSizeChanged { receipt.natural(it.height) }
}

private data class HomeProcessPlacement(val owner: HomeProcessRecovery, val reached: Boolean) : ModifierNodeElement<HomeProcessNode>() {
    override fun create() = HomeProcessNode(owner, reached)
    override fun update(node: HomeProcessNode) { node.update(owner, reached) }
}

private class HomeProcessNode(var owner: HomeProcessRecovery, var reached: Boolean) : Modifier.Node(), LayoutModifierNode {
    fun update(next: HomeProcessRecovery, reached: Boolean) {
        if (owner !== next) {
            owner.requestMeasurement = null
            owner = next
            if (isAttached) owner.requestMeasurement = { invalidateMeasurement() }
        }
        this.reached = reached
    }
    override fun onAttach() { owner.requestMeasurement = { invalidateMeasurement() } }
    override fun onDetach() { owner.requestMeasurement = null }
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): androidx.compose.ui.layout.MeasureResult {
        val child = measurable.measure(constraints)
        val actual = !isLookingAhead
        return layout(child.width, child.height) {
            child.placeRelative(0, 0)
            if (actual) owner.placed(reached)
        }
    }
}
