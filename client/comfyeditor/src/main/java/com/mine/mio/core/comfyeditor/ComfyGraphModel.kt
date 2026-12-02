package com.mine.mio.core.comfyeditor

import androidx.compose.ui.geometry.Offset

internal const val HeaderHeight = 36f
internal const val PortTopPadding = 4f
internal const val PortRowHeight = 30f
internal const val WidgetSectionGap = 6f
internal const val WidgetCapsuleHeight = 26f
internal const val WidgetMultilineHeight = 76f
internal const val WidgetRowGap = 5f
internal const val CardBottomPadding = 10f
internal const val PortInset = 9f

internal data class Socket(val node: String, val name: String, val type: String, val slot: Int, val output: Boolean)
internal data class Wire(val from: Socket, val to: Socket)

internal enum class WidgetKind { CAPSULE, MULTILINE, BOOLEAN }

internal data class CardWidget(
    val name: String,
    val label: String,
    val value: String,
    val kind: WidgetKind,
    val exposedKey: String?,
    val isRandomSeed: Boolean,
    val topOffset: Float,
    val height: Float,
)

internal data class GraphCard(
    val id: String,
    val type: String,
    val title: String,
    val inputs: List<Socket>,
    val outputs: List<Socket>,
    val widgets: List<CardWidget>,
    val width: Float,
    val height: Float,
    val textScale: Float,
) {
    inline fun forEachPort(action: (Socket) -> Unit) {
        inputs.forEach(action)
        outputs.forEach(action)
    }

    val headerHeight get() = HeaderHeight * textScale
    val portTopPadding get() = PortTopPadding * textScale
    val rowHeight get() = PortRowHeight * textScale

    fun anchor(port: Socket): Offset = Offset(
        if (port.output) width - PortInset else PortInset,
        headerHeight + portTopPadding + (port.slot + .5f) * rowHeight,
    )

    fun widgetAt(localY: Float): CardWidget? =
        widgets.firstOrNull { localY in it.topOffset..(it.topOffset + it.height) }
}
