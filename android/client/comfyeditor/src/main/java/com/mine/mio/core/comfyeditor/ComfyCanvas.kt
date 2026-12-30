package com.mine.mio.core.comfyeditor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.AppSnackbarHost
import com.mine.mio.core.designsystem.component.AppSnackbarPlacement
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.LocalAppSnackbarState
import com.mine.mio.core.designsystem.component.graphPortGestures
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlin.math.roundToInt

private val ToolbarHeight = 40.dp
private val ToolbarButtonSize = 36.dp
private val ToolbarIconSize = 18.dp
private val ZoomTextMinWidth = 42.dp

@Composable
internal fun ComfyCanvas(state: ComfyEditorState, layout: ComfyGraphLayout) {
    val current by rememberUpdatedState(layout)
    val density = LocalDensity.current.density
    val globalSnackbar = LocalAppSnackbarState.current
    val localSnackbar = remember { AppSnackbarState() }
    val snackbar = globalSnackbar ?: localSnackbar
    val canvasColor = LocalSurfaceEngine.current.pageCanvasColor()
    fun world(px: Offset) = state.world(px / density)
    fun hit(px: Offset) = current.hit(world(px), 23f / state.zoom, state::position)

    LaunchedEffect(state.error, snackbar) {
        if (state.error.isNotEmpty()) {
            snackbar.show(state.error, AppSnackbarType.Error)
            state.error = ""
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .surface(pageCanvasSurface(canvasColor), RectangleShape)
            .onSizeChanged { state.resize(Size(it.width / density, it.height / density)) },
    ) {
        LaunchedEffect(state.viewport, state.centerOnOpen, layout) {
            if (state.centerOnOpen && !state.viewport.isEmpty() && layout.cards.isNotEmpty()) {
                state.fit(layout, initial = true)
                state.centerOnOpen = false
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphPortGestures(
                    isOutput = { p: Socket -> p.output },
                    hitPort = { px, _ -> hit(px) },
                    onTap = state::tap,
                    onDrag = { p, px, _ -> state.dragPort(p, world(px)) },
                    onRelease = { state.finish(state.pointer?.let { current.hit(it, 23f / state.zoom, state::position) }) },
                    onCancel = state::cancelConnection,
                )
                .canvasGestures(state) { current },
        ) {
            ComfyWires(state, layout)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                GraphCards(state, layout)
            }
        }
        if (globalSnackbar == null) {
            AppSnackbarHost(
                state = localSnackbar,
                modifier = Modifier.align(Alignment.TopCenter),
                placement = AppSnackbarPlacement.Top,
            )
        }
        CanvasToolbar(
            state = state,
            layout = layout,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = Dimens.pageSideInset, bottom = Dimens.segmentTabClearance),
        )
        ComfyMinimap(
            state = state,
            layout = layout,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = Dimens.pageSideInset, bottom = Dimens.segmentTabClearance),
        )
    }
}

@Composable
private fun CanvasToolbar(state: ComfyEditorState, layout: ComfyGraphLayout, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.styleColors.colorScheme
    val pillShape = MaterialTheme.mioShapes.pill
    val icons = LocalMioIconPack.current
    Box(
        modifier = modifier
            .heightIn(min = ToolbarHeight)
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar), pillShape),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MaterialTheme.mioSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs),
        ) {
            ToolbarTextAction("−", "缩小") { state.transform(state.viewport.center, Offset.Zero, .8f) }
            Box(
                modifier = Modifier
                    .heightIn(min = ToolbarButtonSize)
                    .widthIn(min = ZoomTextMinWidth)
                    .clip(pillShape)
                    .clickable(role = Role.Button) {
                        if (!state.viewport.isEmpty() && state.zoom > 0f) {
                            state.transform(state.viewport.center, Offset.Zero, 1f / state.zoom)
                        }
                    }
                    .padding(horizontal = MaterialTheme.mioSpacing.xs),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${(state.zoom * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                )
            }
            ToolbarTextAction("+", "放大") { state.transform(state.viewport.center, Offset.Zero, 1.25f) }
            ToolbarIconAction(icons.resolve(MioIconKey.Restore), "适配全图") { state.fit(layout) }
            ToolbarIconAction(icons.resolve(MioIconKey.Add), "添加节点") {
                val target = if (state.viewport.isEmpty()) Offset.Zero else state.world(state.viewport.center)
                state.addingAt = target
            }
        }
    }
}

@Composable
private fun ToolbarTextAction(label: String, desc: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(ToolbarButtonSize)
            .clip(MaterialTheme.mioShapes.pill)
            .clickable(role = Role.Button, onClickLabel = desc, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.styleColors.colorScheme.onSurface)
    }
}

@Composable
private fun ToolbarIconAction(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(ToolbarButtonSize)
            .clip(MaterialTheme.mioShapes.pill)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = MaterialTheme.styleColors.colorScheme.onSurface, modifier = Modifier.size(ToolbarIconSize))
    }
}

private fun Modifier.canvasGestures(state: ComfyEditorState, layout: () -> ComfyGraphLayout) =
    pointerInput(state) {
        var lastTap = 0L
        var lastPoint = Offset.Unspecified
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!down.isConsumed) {
                val start = state.world(down.position / density)
                val node = layout().cards.values.lastOrNull { c ->
                    Rect(state.position(c.id), Size(c.width, c.height)).contains(start)
                }
                var moved = false
                var transformed = false
                try {
                    do {
                        val event = awaitPointerEvent()
                        val pointer = event.changes.firstOrNull { it.id == down.id }
                        if (event.changes.count { it.pressed } > 1) {
                            transformed = true
                            state.finishMove()
                            state.cancelConnection()
                            state.transform(
                                event.calculateCentroid(false) / density,
                                event.calculatePan() / density,
                                event.calculateZoom(),
                            )
                        } else if (!transformed && pointer != null) {
                            val delta = pointer.position - down.position
                            if (delta.getDistance() > viewConfiguration.touchSlop) moved = true
                            if (moved) {
                                if (node == null) state.pan += pointer.positionChange() / density
                                else {
                                    state.moving = node.id
                                    state.delta = delta / (density * state.zoom)
                                }
                            } else if (!pointer.pressed) {
                                state.cancelConnection()
                                if (node != null) {
                                    val localY = start.y - state.position(node.id).y
                                    state.openInspector(node.id, node.widgetAt(localY)?.name)
                                } else if (pointer.uptimeMillis - lastTap in 1..viewConfiguration.doubleTapTimeoutMillis &&
                                    lastPoint.isSpecified &&
                                    (pointer.position - lastPoint).getDistance() < viewConfiguration.touchSlop * 2
                                ) {
                                    state.addingAt = start
                                    lastTap = 0L
                                } else {
                                    lastTap = pointer.uptimeMillis
                                    lastPoint = pointer.position
                                }
                            }
                        }
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    state.finishMove()
                } finally {
                    state.moving = null
                    state.delta = Offset.Zero
                }
            }
        }
    }
