package com.mine.mio.core.comfyeditor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.comfy.WorkflowImport
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.serialization.json.JsonObject

private val MinimapCloseButtonSize = 22.dp
private val MinimapCanvasCorner = 8.dp
private val MinimapNodeCorner = 2.dp
private val MinimapViewportCorner = 3.dp
private val MinimapViewportStroke = 1.2.dp

private val MinimapButtonSize = 40.dp
private val MinimapButtonIcon = 18.dp
private val MinimapWidth = 164.dp
private val MinimapCanvasHeight = 96.dp
private val MinimapCorner = 14.dp
private val MinimapHeaderHeight = 28.dp
private val MinimapCloseIcon = 14.dp
private val MinimapElevation = 4.dp
private const val MinimapWorldPadding = 80f

@Composable
internal fun ComfyMinimap(
    state: ComfyEditorState,
    layout: ComfyGraphLayout,
    modifier: Modifier = Modifier,
) {
    if (layout.cards.isEmpty()) return
    if (!state.minimapExpanded) {
        MinimapTogglePill(onClick = { state.minimapExpanded = true }, modifier = modifier)
        return
    }
    val minimapShape = MaterialTheme.mioShapes.shapeFor(MinimapCorner)
    Box(
        modifier = modifier
            .width(MinimapWidth)
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar), minimapShape),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MinimapHeaderHeight)
                    .padding(horizontal = MaterialTheme.mioSpacing.compact),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "小地图",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.secondary,
                )
                Box(
                    modifier = Modifier
                        .size(MinimapCloseButtonSize)
                        .clip(MaterialTheme.mioShapes.pill)
                        .clickable(role = Role.Button) { state.minimapExpanded = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.Close),
                        contentDescription = "收起小地图",
                        tint = MaterialTheme.textColors.secondary,
                        modifier = Modifier.size(MinimapCloseIcon),
                    )
                }
            }
            MinimapCanvas(state = state, layout = layout)
        }
    }
}

@Composable
private fun MinimapTogglePill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.styleColors.colorScheme
    val pillShape = MaterialTheme.mioShapes.pill
    Box(
        modifier = modifier
            .size(MinimapButtonSize)
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Pill), pillShape),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(pillShape)
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Layout),
                contentDescription = "展开小地图",
                tint = colors.onSurface,
                modifier = Modifier.size(MinimapButtonIcon),
            )
        }
    }
}

@Composable
private fun MinimapCanvas(state: ComfyEditorState, layout: ComfyGraphLayout) {
    val colors = MaterialTheme.styleColors.colorScheme
    val canvasBg = LocalSurfaceEngine.current.insetContainerColor()
    val outputColor = MaterialTheme.extendColors.green6
    val sharpGeometry = MaterialTheme.mioShapes.isSharpGeometry
    val latestLayout = rememberUpdatedState(layout)
    val bounds = computeWorldBounds(state, layout)

    fun moveViewportTo(local: Offset, canvasSize: Size) {
        val currentBounds = computeWorldBounds(state, latestLayout.value)
        val projection = projectBounds(currentBounds, canvasSize) ?: return
        val worldX = currentBounds.left + (local.x - projection.offsetX) / projection.scale
        val worldY = currentBounds.top + (local.y - projection.offsetY) / projection.scale
        if (!state.viewport.isEmpty()) {
            state.pan = Offset(state.viewport.width / 2f, state.viewport.height / 2f) -
                Offset(worldX, worldY) * state.zoom
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(MinimapCanvasHeight)
            .padding(start = MaterialTheme.mioSpacing.sm, end = MaterialTheme.mioSpacing.sm, bottom = MaterialTheme.mioSpacing.sm)
            .pointerInput(state) {
                detectTapGestures { pos -> moveViewportTo(pos, Size(size.width.toFloat(), size.height.toFloat())) }
            }
            .pointerInput(state) {
                detectDragGestures { change, _ ->
                    change.consume()
                    moveViewportTo(change.position, Size(size.width.toFloat(), size.height.toFloat()))
                }
            },
    ) {
        drawRoundRect(
            color = canvasBg,
            cornerRadius = if (sharpGeometry) CornerRadius.Zero else CornerRadius(MinimapCanvasCorner.toPx()),
        )
        val projection = projectBounds(bounds, size) ?: return@Canvas
        val nodeCorner = if (sharpGeometry) CornerRadius.Zero else CornerRadius(MinimapNodeCorner.toPx())
        for (card in layout.cards.values) {
            val pos = state.position(card.id)
            val left = projection.offsetX + (pos.x - bounds.left) * projection.scale
            val top = projection.offsetY + (pos.y - bounds.top) * projection.scale
            val w = (card.width * projection.scale).coerceAtLeast(4f)
            val h = (card.height * projection.scale).coerceAtLeast(3f)
            val fill = when {
                card.id == state.selected -> colors.primary
                card.id == state.doc.output -> outputColor
                else -> colors.primary.copy(alpha = 0.45f)
            }
            drawRoundRect(fill, Offset(left, top), Size(w, h), nodeCorner)
        }
        if (!state.viewport.isEmpty()) {
            val viewTopLeft = state.world(Offset.Zero)
            val viewBottomRight = state.world(Offset(state.viewport.width, state.viewport.height))
            val vx = projection.offsetX + (viewTopLeft.x - bounds.left) * projection.scale
            val vy = projection.offsetY + (viewTopLeft.y - bounds.top) * projection.scale
            val vw = (viewBottomRight.x - viewTopLeft.x) * projection.scale
            val vh = (viewBottomRight.y - viewTopLeft.y) * projection.scale
            drawRoundRect(
                color = colors.onSurface.copy(alpha = 0.85f),
                topLeft = Offset(vx, vy),
                size = Size(vw.coerceAtLeast(8f), vh.coerceAtLeast(8f)),
                cornerRadius = if (sharpGeometry) CornerRadius.Zero else CornerRadius(MinimapViewportCorner.toPx()),
                style = Stroke(width = MinimapViewportStroke.toPx()),
            )
        }
    }
}

private data class MinimapProjection(val scale: Float, val offsetX: Float, val offsetY: Float)

private fun computeWorldBounds(state: ComfyEditorState, layout: ComfyGraphLayout): Rect {
    val cards = layout.cards.values
    var minX = cards.minOf { state.position(it.id).x }
    var minY = cards.minOf { state.position(it.id).y }
    var maxX = cards.maxOf { state.position(it.id).x + it.width }
    var maxY = cards.maxOf { state.position(it.id).y + it.height }
    if (!state.viewport.isEmpty()) {
        val v0 = state.world(Offset.Zero)
        val v1 = state.world(Offset(state.viewport.width, state.viewport.height))
        minX = minOf(minX, v0.x)
        minY = minOf(minY, v0.y)
        maxX = maxOf(maxX, v1.x)
        maxY = maxOf(maxY, v1.y)
    }
    return Rect(
        left = minX - MinimapWorldPadding,
        top = minY - MinimapWorldPadding,
        right = maxX + MinimapWorldPadding,
        bottom = maxY + MinimapWorldPadding,
    )
}

private fun projectBounds(bounds: Rect, canvas: Size): MinimapProjection? {
    if (canvas.width <= 0f || canvas.height <= 0f || bounds.width <= 0f || bounds.height <= 0f) return null
    val pad = 8f
    val availW = (canvas.width - pad * 2).coerceAtLeast(1f)
    val availH = (canvas.height - pad * 2).coerceAtLeast(1f)
    val scale = minOf(availW / bounds.width, availH / bounds.height)
    val ox = pad + (availW - bounds.width * scale) / 2f
    val oy = pad + (availH - bounds.height * scale) / 2f
    return MinimapProjection(scale, ox, oy)
}

@Preview(showBackground = true)
@Composable
private fun ComfyMinimapPreview() {
    val graph = WorkflowImport.read(
        """{"1":{"class_type":"KSampler","inputs":{}},"2":{"class_type":"SaveImage","inputs":{}}}""",
    )
    val layout = ComfyGraphLayout(graph, JsonObject(emptyMap()))
    val state = ComfyEditorState(graph).apply { minimapExpanded = true }
    MioTheme(darkTheme = true) {
        Box(Modifier.padding(Dimens.spacingM)) {
            ComfyMinimap(state, layout)
        }
    }
}
