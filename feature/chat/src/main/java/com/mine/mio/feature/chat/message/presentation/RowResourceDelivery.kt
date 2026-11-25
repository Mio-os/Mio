package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.unit.Constraints

/** One actual row payload owns its required visible resources; unrelated rows never join it. */
internal class RowResourceDelivery {
    private val slots = mutableStateMapOf<Any, Ticket>()
    val ready: Boolean get() = slots.values.all { it.ready }

    fun register(slot: Any, source: Any?, ready: Boolean = false, requiresGeometry: Boolean = false): Ticket =
        Ticket(this, slot, source, ready, requiresGeometry).also { slots[slot] = it }

    class Ticket internal constructor(
        private val owner: RowResourceDelivery,
        private val slot: Any,
        val source: Any?,
        initialReady: Boolean,
        private val requiresGeometry: Boolean,
    ) {
        private var sourceReady by mutableStateOf(initialReady)
        internal var naturalHeight: Int? by mutableStateOf(null)
            private set
        private var placedHeight: Int? by mutableStateOf(null)
        private var placedEpoch = -1L
        internal var epoch = 0L
            private set
        private val current: Boolean get() = owner.slots[slot] === this
        internal val ready: Boolean get() = sourceReady && (!requiresGeometry ||
            naturalHeight != null && placedHeight == naturalHeight && placedEpoch == epoch)

        fun reportReady(value: Boolean) {
            if (!current || sourceReady == value) return
            sourceReady = value
            epoch++
            placedHeight = null
        }

        fun natural(height: Int) { if (current) naturalHeight = height }

        internal fun placed(actual: Int, measuredEpoch: Long) {
            if (!current || measuredEpoch != epoch || naturalHeight == null) return
            placedEpoch = measuredEpoch
            placedHeight = actual
        }

        fun dispose() {
            if (current) owner.slots.remove(slot)
        }
    }
}

internal val LocalRowResourceDelivery = compositionLocalOf<RowResourceDelivery?> { null }

/** Put this inside entry placement: outer decoration can occupy space before its content
 * actually appears, but only a real nonzero child placement satisfies source delivery. */
@Composable
internal fun Modifier.rowContentPlaced(source: Any): Modifier {
    val owner = LocalRowResourceDelivery.current ?: return this
    val slot = remember { Any() }
    val ticket = remember(owner, slot, source) { owner.register(slot, source, ready = false) }
    DisposableEffect(ticket) { onDispose { ticket.dispose() } }
    return onPlaced { if (it.size.height > 0) ticket.reportReady(true) }
}

@Composable
internal fun reportRowResourceReady(source: Any?, ready: Boolean) {
    val owner = LocalRowResourceDelivery.current ?: return
    val slot = remember { Any() }
    val ticket = remember(owner, slot, source) { owner.register(slot, source, ready) }
    DisposableEffect(ticket) { onDispose { ticket.dispose() } }
    SideEffect { ticket.reportReady(ready) }
}

internal data class RowResourceGeometry(val outer: Modifier, val inner: Modifier)

@Composable
internal fun rememberRowResourceGeometry(source: Any?, sourceReady: Boolean): RowResourceGeometry? {
    val owner = LocalRowResourceDelivery.current ?: return null
    val slot = remember { Any() }
    val ticket = remember(owner, slot, source) { owner.register(slot, source, sourceReady, requiresGeometry = true) }
    DisposableEffect(ticket) { onDispose { ticket.dispose() } }
    return RowResourceGeometry(Modifier.then(ResourcePlacedElement(ticket, sourceReady)), Modifier.then(ResourceNaturalElement(ticket)))
}

private data class ResourceNaturalElement(val ticket: RowResourceDelivery.Ticket) : ModifierNodeElement<ResourceNaturalNode>() {
    override fun create() = ResourceNaturalNode(ticket)
    override fun update(node: ResourceNaturalNode) {
        if (node.ticket !== ticket) {
            node.ticket = ticket
            node.invalidateMeasurement()
        }
    }
}

private class ResourceNaturalNode(var ticket: RowResourceDelivery.Ticket) : Modifier.Node(), LayoutModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val captured = ticket
        val child = measurable.measure(constraints)
        if (!isLookingAhead) captured.natural(child.height)
        return layout(child.width, child.height) { child.placeRelative(0, 0) }
    }
}

private data class ResourcePlacedElement(val ticket: RowResourceDelivery.Ticket, val sourceReady: Boolean) :
    ModifierNodeElement<ResourcePlacedNode>() {
    override fun create() = ResourcePlacedNode(ticket, sourceReady)
    override fun update(node: ResourcePlacedNode) { node.update(ticket, sourceReady) }
}

private class ResourcePlacedNode(var ticket: RowResourceDelivery.Ticket, private var sourceReady: Boolean) :
    Modifier.Node(), LayoutModifierNode, LayoutAwareModifierNode {
    private data class Measured(val ticket: RowResourceDelivery.Ticket, val epoch: Long)
    private var measured: Measured? = null

    fun update(next: RowResourceDelivery.Ticket, ready: Boolean) {
        if (ticket !== next || sourceReady != ready) {
            ticket = next
            sourceReady = ready
            ticket.reportReady(ready)
            measured = null
            invalidateMeasurement()
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val captured = ticket
        val measuredEpoch = captured.epoch
        val child = measurable.measure(constraints)
        if (!isLookingAhead) measured = Measured(captured, measuredEpoch)
        return layout(child.width, child.height) { child.placeRelative(0, 0) }
    }

    // animateContentSize can remeasure its child while the unchanged outer size reuses an
    // older MeasureResult. Natural size belongs exclusively to the inner measurement;
    // actual size is read from this real placement, never an old closure's natural size.
    override fun onPlaced(coordinates: LayoutCoordinates) {
        val actual = measured ?: return
        actual.ticket.placed(coordinates.size.height, actual.epoch)
    }

    override fun onReset() { measured = null }
    override fun onDetach() { measured = null }
}
