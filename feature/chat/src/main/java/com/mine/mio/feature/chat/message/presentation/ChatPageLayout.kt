package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.unit.Constraints

// Wrap the actual LazyColumn, outside row placement modifiers. Receipt delivery happens only
// after all children actually placed by this page transaction had a chance to report.
@Composable
internal fun Modifier.chatPageLayout(
    bridge: ChatLayoutBridge,
    onReceipt: (LayoutReceipt) -> Unit,
): Modifier = then(ChatPageLayoutElement(bridge, bridge.capturePlacementLease(), null, onReceipt))

@Composable
internal fun Modifier.chatPageLayout(
    bridge: ChatLayoutBridge, visibleKeys: () -> Set<String>, onReceipt: (LayoutReceipt) -> Unit,
): Modifier = then(ChatPageLayoutElement(bridge, bridge.capturePlacementLease(), visibleKeys, onReceipt))

private data class ChatPageLayoutElement(
    val bridge: ChatLayoutBridge, val lease: PlacementLease, val visibleKeys: (() -> Set<String>)?, val onReceipt: (LayoutReceipt) -> Unit,
) : ModifierNodeElement<ChatPageLayoutNode>() {
    override fun create() = ChatPageLayoutNode(this)
    override fun update(node: ChatPageLayoutNode) = node.update(this)
}

private class ChatPageLayoutNode(private var inputs: ChatPageLayoutElement) : Modifier.Node(), LayoutModifierNode {
    override fun onAttach() { inputs.bridge.attachPage(this) { invalidateMeasurement() } }
    override fun onDetach() { inputs.bridge.detachPage(this) }
    fun update(value: ChatPageLayoutElement) {
        val changed = inputs.bridge !== value.bridge || inputs.lease != value.lease
        if (isAttached && inputs.bridge !== value.bridge) {
            inputs.bridge.detachPage(this)
            value.bridge.attachPage(this) { invalidateMeasurement() }
        }
        inputs = value
        if (changed) invalidateMeasurement()
    }
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val captured = inputs
        val child = measurable.measure(constraints)
        val actual = !isLookingAhead
        return layout(child.width, child.height) {
            val pass = if (actual) captured.bridge.beginLayoutPass(child.height, captured.lease) else null
            try { child.placeRelative(0, 0) } finally {
                if (pass != null) captured.bridge.endLayoutPass(pass, captured.visibleKeys?.invoke())?.let(captured.onReceipt)
            }
        }
    }
}
