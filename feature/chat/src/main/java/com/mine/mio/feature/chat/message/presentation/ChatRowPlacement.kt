package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt

// Reports the payload that really passed through measurement and placement, rather than
// the latest published row or a SideEffect. The viewport defines the receipt's coordinates.
@Composable
internal fun Modifier.chatRowPlacement(
    row: ChatRow,
    bridge: ChatLayoutBridge,
    viewport: () -> LayoutCoordinates?,
    onReceipt: (LayoutReceipt) -> Unit,
): Modifier = then(ChatRowPlacementElement(row.key, row.payloadRevision, bridge,
    bridge.capturePlacementLease(), viewport, onReceipt))

private data class ChatRowPlacementElement(
    val key: RowKey,
    val revision: Long,
    val bridge: ChatLayoutBridge,
    val lease: PlacementLease,
    val viewport: () -> LayoutCoordinates?,
    val onReceipt: (LayoutReceipt) -> Unit,
) : ModifierNodeElement<ChatRowPlacementNode>() {
    override fun create() = ChatRowPlacementNode(this)
    override fun update(node: ChatRowPlacementNode) { node.update(this) }
}

private class ChatRowPlacementNode(var inputs: ChatRowPlacementElement) :
    Modifier.Node(), LayoutModifierNode, GlobalPositionAwareModifierNode {
    private data class Measured(val inputs: ChatRowPlacementElement, val height: Int)
    private var measured: Measured? = null

    fun update(value: ChatRowPlacementElement) {
        val previous = inputs
        val changed = previous.key != value.key || previous.revision != value.revision ||
            previous.bridge !== value.bridge || previous.lease != value.lease
        inputs = value
        if (changed) {
            previous.bridge.reportRowDisposed(previous.key, previous.lease)
            measured = null
            invalidateMeasurement()
        }
    }

    override fun onReset() {
        inputs.bridge.reportRowDisposed(inputs.key, inputs.lease)
        measured = null
    }

    override fun onDetach() {
        inputs.bridge.reportRowDisposed(inputs.key, inputs.lease)
        measured = null
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val captured = inputs
        val child = measurable.measure(constraints)
        if (!isLookingAhead) measured = Measured(captured, child.height)
        return layout(child.width, child.height) { child.placeRelative(0, 0) }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val actual = measured ?: return
        val viewport = actual.inputs.viewport() ?: return
        if (!coordinates.isAttached || !viewport.isAttached) return
        val top = viewport.localPositionOf(coordinates, Offset.Zero).y.roundToInt()
        val bottom = viewport.localPositionOf(coordinates, Offset(0f, coordinates.size.height.toFloat())).y.roundToInt()
        val receipt = actual.inputs.bridge.placeRowAndEvaluate(
            PlacedRowFact(actual.inputs.key, actual.inputs.revision, top, bottom, actual.height),
            actual.inputs.lease,
            viewport.size.height,
        )
        if (receipt != null) inputs.onReceipt(receipt)
    }
}
