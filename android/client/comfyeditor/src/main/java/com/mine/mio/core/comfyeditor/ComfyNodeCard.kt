package com.mine.mio.core.comfyeditor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.comfy.WorkflowImport
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.colorSwatchSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.serialization.json.JsonObject

private val NodeHeaderGap = 7.dp
private val PortHighlightBorder = 2.5.dp
private val PortNormalBorder = 1.8.dp

private val CardCorner = 12.dp
private val HeaderSidePadding = 10.dp
private val StatusDotSize = 8.dp
private val PortDotSize = 9.dp

internal fun socketColor(type: String, colors: ExtendColors): Color = when (type) {
    "MODEL" -> colors.comfyModel
    "CLIP" -> colors.comfyClip
    "VAE" -> colors.comfyVae
    "CONDITIONING" -> colors.comfyConditioning
    "LATENT" -> colors.comfyLatent
    "IMAGE" -> colors.comfyImage
    "MASK" -> colors.comfyMask
    "VIDEO" -> colors.comfyVideo
    else -> colors.comfyFallback
}

@Composable
internal fun ComfyNodeCard(card: GraphCard, wired: Set<Socket>, state: ComfyEditorState) {
    val ext = MaterialTheme.extendColors
    val selected = card.id == state.selected
    val isOutput = state.doc.output == card.id
    val shape = MaterialTheme.mioShapes.shapeFor(CardCorner)
    val nodeStyle = LocalSurfaceEngine.current.surface(
        if (selected) SurfaceSlot.CardSelected else SurfaceSlot.Card,
    )
    Box(
        modifier = Modifier
            .size(card.width.dp, card.height.dp)
            .surface(nodeStyle, shape),
    ) {
        Column(modifier = Modifier.fillMaxSize().clip(shape)) {
            NodeHeader(card = card, selected = selected, isOutput = isOutput, outputDotColor = ext.green6, state = state)
            Spacer(Modifier.height(card.portTopPadding.dp))
            repeat(maxOf(card.inputs.size, card.outputs.size)) { i ->
                Row(
                    modifier = Modifier.fillMaxWidth().height(card.rowHeight.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    card.inputs.getOrNull(i)?.let { SocketLabel(it, it in wired, state) }
                    Spacer(Modifier.weight(1f))
                    card.outputs.getOrNull(i)?.let { SocketLabel(it, it in wired, state) }
                }
            }
            if (card.widgets.isNotEmpty()) {
                Spacer(Modifier.height((WidgetSectionGap * card.textScale).dp))
                NodeWidgetsColumn(widgets = card.widgets, textScale = card.textScale)
            }
        }
    }
}

@Composable
private fun NodeHeader(
    card: GraphCard,
    selected: Boolean,
    isOutput: Boolean,
    outputDotColor: Color,
    state: ComfyEditorState,
) {
    val colors = MaterialTheme.styleColors.colorScheme
    val engine = LocalSurfaceEngine.current
    val divider = colors.outlineVariant.copy(alpha = 0.55f)
    val dotColor = when {
        isOutput -> outputDotColor
        selected -> colors.primary
        else -> colors.outline.copy(alpha = 0.7f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(card.headerHeight.dp)
            .surface(pageCanvasSurface(engine.insetContainerColor()), RectangleShape)
            .drawBehind {
                drawLine(divider, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
            }
            .semantics { onClick("编辑节点") { state.openInspector(card.id); true } }
            .padding(horizontal = HeaderSidePadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NodeHeaderGap),
    ) {
        Box(
            Modifier
                .size(StatusDotSize)
                .surface(colorSwatchSurface(dotColor), CircleShape), // geometric-primitive: ComfyUI node status dot
        )
        Text(
            text = card.title,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isOutput) {
            val badgeShape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.xsCorner)
            Text(
                text = "输出",
                style = MaterialTheme.typography.labelSmall,
                color = engine.badgeContentColor(),
                modifier = Modifier
                    .surface(engine.surface(SurfaceSlot.Badge, null), badgeShape)
                    .padding(horizontal = MaterialTheme.mioSpacing.sm, vertical = MaterialTheme.mioSpacing.xxs),
            )
        }
    }
}

@Composable
private fun SocketLabel(socket: Socket, connected: Boolean, state: ComfyEditorState) {
    val tint = socketColor(socket.type, MaterialTheme.extendColors)
    val armed = state.armed
    val highlight = armed == socket ||
        (armed != null && (state.compatible(armed, socket) || state.compatible(socket, armed)))
    val display = ComfyCatalogMeta.portDisplayName(socket.name)
    val unpluggedFill = LocalSurfaceEngine.current.cardContainerColor()
    val dot: @Composable () -> Unit = {
        val fill = if (connected || highlight) tint else unpluggedFill
        Box(
            modifier = Modifier
                .size(PortDotSize)
                .surface(
                    colorSwatchSurface(
                        color = fill,
                        borderColor = if (highlight) MaterialTheme.styleColors.colorScheme.primary else tint,
                        borderWidth = if (highlight) PortHighlightBorder else PortNormalBorder,
                    ),
                    CircleShape, // geometric-primitive: ComfyUI circular node port socket
                ),
        )
    }
    Row(
        modifier = Modifier
            .padding(horizontal = (PortInset - PortDotSize.value / 2f).dp)
            .semantics(mergeDescendants = true) {
                contentDescription = (if (socket.output) "输出 " else "输入 ") + socket.name + " · " + socket.type
                onClick { state.tap(socket); true }
            },
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!socket.output) dot()
        Text(
            text = display,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (socket.output) dot()
    }
}

@Preview(showBackground = true)
@Composable
private fun ComfyNodeCardPreview() {
    val graph = remember {
        WorkflowImport.read(
            """{"1":{"class_type":"KSampler","inputs":{"seed":0,"steps":20,"cfg":8.0,"sampler_name":"euler_ancestral_cfg_pp","scheduler":"simple","denoise":1.0}}}""",
        )
    }
    val layout = remember { ComfyGraphLayout(graph, JsonObject(emptyMap())) }
    val state = remember { ComfyEditorState(graph) }
    MioTheme(darkTheme = true) {
        Box(Modifier.surface(pageCanvasSurface(MaterialTheme.styleColors.colorScheme.surfaceContainerLow), RectangleShape).padding(16.dp)) {
            ComfyNodeCard(layout.cards.getValue("1"), layout.wired, state)
        }
    }
}
