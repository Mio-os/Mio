package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet as M3ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceShadowLayer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.launch

private val NeuDialogPadding = 24.dp
private val NeuDialogIconBottom = 16.dp
private val NeuDialogTitleBottom = 16.dp
private val NeuDialogTextBottom = 24.dp
private val NeuDialogButtonsMainGap = 8.dp
private val NeuDialogButtonsCrossGap = 12.dp
private val NeuMaxShadowRoom = 16.dp

private val NeuDragHandleWidth = 40.dp
private val NeuDragHandleHeight = 5.dp
private val NeuDragHandlePadV = 14.dp

private val NeuZeroCornerSize = CornerSize(0.dp)
private const val NeuSheetDragHandleLabel = "拖动手柄"
private const val NeuSheetDismissLabel = "关闭"
private const val NeuSheetExpandLabel = "展开"
private const val NeuSheetCollapseLabel = "收起"

internal fun neumorphismSliceShape(
    base: Shape,
    openTop: Boolean,
    openBottom: Boolean,
): Shape {
    if (!openTop && !openBottom) return base
    if (base is CornerBasedShape) {
        return base.copy(
            topStart = if (openTop) NeuZeroCornerSize else base.topStart,
            topEnd = if (openTop) NeuZeroCornerSize else base.topEnd,
            bottomEnd = if (openBottom) NeuZeroCornerSize else base.bottomEnd,
            bottomStart = if (openBottom) NeuZeroCornerSize else base.bottomStart,
        )
    }
    return base
}

internal fun neumorphismOuterShadowPadding(layers: List<SurfaceShadowLayer>): PaddingValues {
    if (layers.isEmpty()) return PaddingValues(0.dp)
    var start = 0.dp
    var top = 0.dp
    var end = 0.dp
    var bottom = 0.dp
    for (layer in layers) {
        if (layer.color.alpha <= 0f) continue
        val reach = (layer.radius + layer.spread).coerceAtLeast(0.dp)
        start = maxOf(start, (reach - layer.offsetX).coerceAtLeast(0.dp))
        top = maxOf(top, (reach - layer.offsetY).coerceAtLeast(0.dp))
        end = maxOf(end, (reach + layer.offsetX).coerceAtLeast(0.dp))
        bottom = maxOf(bottom, (reach + layer.offsetY).coerceAtLeast(0.dp))
    }
    return PaddingValues(
        start = start.coerceAtMost(NeuMaxShadowRoom),
        top = top.coerceAtMost(NeuMaxShadowRoom),
        end = end.coerceAtMost(NeuMaxShadowRoom),
        bottom = bottom.coerceAtMost(NeuMaxShadowRoom),
    )
}

internal fun neumorphismTopOuterShadowPadding(layers: List<SurfaceShadowLayer>): Dp {
    var top = 0.dp
    for (layer in layers) {
        if (layer.color.alpha <= 0f) continue
        val reach = (layer.radius + layer.spread).coerceAtLeast(0.dp)
        top = maxOf(top, (reach - layer.offsetY).coerceAtLeast(0.dp))
    }
    return top.coerceAtMost(NeuMaxShadowRoom)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun NeumorphismAlertDialogImpl(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier,
    dismissButton: (@Composable () -> Unit)?,
    icon: (@Composable () -> Unit)?,
    title: (@Composable () -> Unit)?,
    text: (@Composable () -> Unit)?,
    shape: Shape?,
    properties: DialogProperties,
) {
    if (!LocalNavForeground.current) return
    val resolvedShape = shape ?: LocalMioStyleKit.current.tokens.shapes.overlay
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val shadowPad = neumorphismOuterShadowPadding(surfaceStyle.outerShadows)
    val scheme = MaterialTheme.styleColors.colorScheme

    BasicAlertDialog(onDismissRequest = onDismissRequest, properties = properties) {
        Box(modifier = Modifier.padding(shadowPad)) {
            Box(
                modifier = modifier
                    .widthIn(min = MaterialTheme.mioBaselines.dialogMinWidth, max = MaterialTheme.mioControls.dialogMaxWidthLg)
                    .surface(surfaceStyle, resolvedShape, hazeState = null),
                propagateMinConstraints = true,
            ) {
                Column(modifier = Modifier.clip(resolvedShape).padding(NeuDialogPadding)) {
                    if (icon != null) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.iconContentColor) {
                            Box(
                                modifier = Modifier
                                    .padding(bottom = NeuDialogIconBottom)
                                    .align(Alignment.CenterHorizontally),
                            ) { icon() }
                        }
                    }
                    if (title != null) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                                Box(
                                    modifier = Modifier
                                        .padding(bottom = NeuDialogTitleBottom)
                                        .align(if (icon == null) Alignment.Start else Alignment.CenterHorizontally),
                                ) { title() }
                            }
                        }
                    }
                    if (text != null) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .padding(bottom = NeuDialogTextBottom)
                                        .align(Alignment.Start),
                                ) { text() }
                            }
                        }
                    }
                    Box(modifier = Modifier.align(Alignment.End)) {
                        CompositionLocalProvider(LocalContentColor provides scheme.primary) {
                            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(NeuDialogButtonsMainGap, Alignment.End),
                                    verticalArrangement = Arrangement.spacedBy(NeuDialogButtonsCrossGap),
                                ) {
                                    dismissButton?.invoke()
                                    confirmButton()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NeumorphismModalBottomSheetImpl(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    sheetState: SheetState?,
    shape: Shape?,
    containerColor: Color?,
    dragHandle: (@Composable () -> Unit)?,
    contentWindowInsets: (@Composable () -> WindowInsets)?,
    properties: ModalBottomSheetProperties,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalNavForeground.current) return
    val baseOverlay = LocalMioStyleKit.current.tokens.shapes.overlay
    val sheetShape = shape ?: neumorphismSliceShape(baseOverlay, openTop = false, openBottom = true)
    val rawSurfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val surfaceStyle = if (containerColor != null) {
        rawSurfaceStyle.copy(fill = SurfaceFill.Solid(containerColor))
    } else {
        rawSurfaceStyle
    }
    val resolvedSheetState = sheetState ?: rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val resolvedInsets = contentWindowInsets ?: { BottomSheetDefaults.windowInsets }
    val topShadowPad = neumorphismTopOuterShadowPadding(surfaceStyle.outerShadows)

    M3ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = resolvedSheetState,
        shape = RectangleShape,
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.styleColors.colorScheme.onSurface,
        tonalElevation = 0.dp,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
        properties = properties,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(top = topShadowPad),
            propagateMinConstraints = true,
        ) {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .surface(surfaceStyle, sheetShape, hazeState = null, openBottom = true),
                propagateMinConstraints = true,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(sheetShape)
                        .windowInsetsPadding(resolvedInsets()),
                ) {
                    if (dragHandle != null) {
                        NeumorphismSheetDragHandleSlot(
                            sheetState = resolvedSheetState,
                            onDismissRequest = onDismissRequest,
                            onLaunch = { action -> scope.launch { action() } },
                            dragHandle = dragHandle,
                        )
                    }
                    content()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NeumorphismSheetDragHandleSlot(
    sheetState: SheetState,
    onDismissRequest: () -> Unit,
    onLaunch: (suspend () -> Unit) -> Unit,
    dragHandle: @Composable () -> Unit,
) {
    val dismissSheet: () -> Unit = {
        onLaunch {
            sheetState.hide()
            if (!sheetState.isVisible) onDismissRequest()
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = NeuSheetDragHandleLabel
                dismiss(label = NeuSheetDismissLabel) { dismissSheet(); true }
                if (sheetState.currentValue == SheetValue.PartiallyExpanded) {
                    expand(label = NeuSheetExpandLabel) { onLaunch { sheetState.expand() }; true }
                } else if (sheetState.hasPartiallyExpandedState) {
                    collapse(label = NeuSheetCollapseLabel) { onLaunch { sheetState.partialExpand() }; true }
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    when {
                        sheetState.currentValue == SheetValue.PartiallyExpanded -> onLaunch { sheetState.expand() }
                        sheetState.hasPartiallyExpandedState -> onLaunch { sheetState.partialExpand() }
                        else -> dismissSheet()
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        dragHandle()
    }
}

@Composable
internal fun NeumorphismSheetDragHandleImpl() {
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val handleStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
    Box(
        modifier = Modifier.padding(vertical = NeuDragHandlePadV),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = NeuDragHandleWidth, height = NeuDragHandleHeight)
                .surface(handleStyle, pillShape, hazeState = null),
        )
    }
}
