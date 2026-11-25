package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt

// Reports the payload that really passed through measurement and placement, rather than
// the latest published row or a SideEffect. The viewport defines the receipt's coordinates.
private val AlwaysRowReady: () -> Boolean = { true }

@Composable
internal fun Modifier.chatRowPlacement(
    row: ChatRow, bridge: ChatLayoutBridge, viewport: () -> LayoutCoordinates?,
): Modifier = chatRowPlacement(row, bridge, AlwaysRowReady, viewport)

@Composable
internal fun Modifier.chatRowPlacement(
    row: ChatRow, bridge: ChatLayoutBridge, ready: () -> Boolean, viewport: () -> LayoutCoordinates?,
): Modifier = then(ChatRowPlacementElement(row.key, row.payloadRevision, bridge,
    bridge.capturePlacementLease(), ready, viewport))

private data class ChatRowPlacementElement(
    val key: RowKey,
    val revision: Long,
    val bridge: ChatLayoutBridge,
    val lease: PlacementLease,
    val ready: () -> Boolean,
    val viewport: () -> LayoutCoordinates?,
) : ModifierNodeElement<ChatRowPlacementNode>() {
    override fun create() = ChatRowPlacementNode(this)
    override fun update(node: ChatRowPlacementNode) { node.update(this) }
}

private class ChatRowPlacementNode(var inputs: ChatRowPlacementElement) :
    Modifier.Node(), LayoutModifierNode, LayoutAwareModifierNode, ObserverModifierNode {
    private data class Measured(val inputs: ChatRowPlacementElement, val height: Int)
    private var measured: Measured? = null
    private var placed: Measured? = null
    private var coordinates: LayoutCoordinates? = null
    private var observedReady: Boolean? = null
    // Callback captures change during ordinary row recomposition. Only semantic identity or
    // an actual readiness transition invalidates this geometry owner.
    override val shouldAutoInvalidate: Boolean get() = false
    override fun onAttach() {
        observedReady = observeReadiness()
        inputs.bridge.registerLiveRow(this, ::currentPlacement)
    }
    private fun observeReadiness(): Boolean {
        var ready = false
        observeReads { ready = inputs.ready() }
        return ready
    }
    override fun onObservedReadsChanged() {
        if (refreshReadiness()) invalidatePlacement()
    }

    private fun refreshReadiness(): Boolean {
        val previous = observedReady
        val next = observeReadiness()
        observedReady = next
        return previous != null && previous != next
    }

    private fun invalidatePlacement(disposed: ChatRowPlacementElement = inputs) {
        disposed.bridge.reportRowDisposed(disposed.key, disposed.lease)
        measured = null
        placed = null
        invalidateMeasurement()
        inputs.bridge.requestPagePlacement()
    }

    fun update(value: ChatRowPlacementElement) {
        val previous = inputs
        val changed = previous.key != value.key || previous.revision != value.revision ||
            previous.bridge !== value.bridge || previous.lease != value.lease
        if (previous.bridge !== value.bridge && isAttached) {
            previous.bridge.removeLiveRow(this)
            value.bridge.registerLiveRow(this, ::currentPlacement)
        }
        inputs = value
        val readinessChanged = isAttached && refreshReadiness()
        if (changed) {
            invalidatePlacement(previous)
        } else if (readinessChanged) {
            invalidatePlacement()
        }
    }

    override fun onReset() {
        inputs.bridge.reportRowDisposed(inputs.key, inputs.lease)
        measured = null
        placed = null
        coordinates = null
        observedReady = null
    }

    override fun onDetach() {
        inputs.bridge.removeLiveRow(this)
        inputs.bridge.reportRowDisposed(inputs.key, inputs.lease)
        measured = null
        placed = null
        coordinates = null
        observedReady = null
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val captured = inputs
        val child = measurable.measure(constraints)
        val actual = Measured(captured, child.height)
        if (!isLookingAhead) measured = actual
        val real = !isLookingAhead
        return layout(child.width, child.height) {
            child.placeRelative(0, 0)
            if (real) {
                placed = actual
                currentPlacement()?.let { it.fact.let { fact -> captured.bridge.reportRowPlaced(fact, captured.lease) } }
            }
        }
    }

    override fun onPlaced(coordinates: LayoutCoordinates) { this.coordinates = coordinates }

    private fun currentPlacement(): LivePlacedRow? {
        val actual = placed?.takeIf { it === measured } ?: return null
        val captured = actual.inputs
        if (captured.key != inputs.key || captured.revision != inputs.revision || captured.lease != inputs.lease ||
            captured.bridge !== inputs.bridge) return null
        if (!Snapshot.withoutReadObservation { inputs.ready() }) return null
        val row = coordinates ?: return null
        val viewport = inputs.viewport() ?: return null
        if (!isAttached || !row.isAttached || !viewport.isAttached || actual.height <= 0 || row.size.height != actual.height) return null
        val top = viewport.localPositionOf(row, Offset.Zero).y.roundToInt()
        val bottom = viewport.localPositionOf(row, Offset(0f, row.size.height.toFloat())).y.roundToInt()
        return LivePlacedRow(captured.lease, PlacedRowFact(captured.key, captured.revision, top, bottom, actual.height))
    }
}
