package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet as M3ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Tab as M3Tab
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.ZeroCornerSize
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
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceShadowLayer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.launch

private val LgDialogContentPadding = 24.dp
private val LgDialogIconBottomPadding = 16.dp
private val LgDialogTitleBottomPadding = 16.dp
private val LgDialogTextBottomPadding = 24.dp
private val LgDialogButtonsMainAxisSpacing = 8.dp
private val LgDialogButtonsCrossAxisSpacing = 12.dp
private val LgDialogMaxShadowRoom = 16.dp
private val LgDragHandleWidth = 36.dp
private val LgDragHandleHeight = 4.dp
private val LgDragHandlePadV = 14.dp
private const val LgDragHandleAlpha = 0.28f
private const val LgSheetDragHandleLabel = "拖动手柄"
private const val LgSheetDismissLabel = "关闭"
private const val LgSheetExpandLabel = "展开"
private const val LgSheetCollapseLabel = "收起"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiquidGlassScrollableTabRowImpl(
    selectedTabIndex: Int,
    modifier: Modifier,
    scrollState: ScrollState?,
    containerColor: Color,
    contentColor: Color,
    edgePadding: Dp,
    indicator: (@Composable TabIndicatorScope.() -> Unit)?,
    divider: (@Composable () -> Unit)?,
    tabs: @Composable () -> Unit,
) {
    val resolvedContentColor = if (contentColor != Color.Unspecified) {
        contentColor
    } else {
        MaterialTheme.styleColors.colorScheme.primary
    }
    val resolvedIndicator: @Composable TabIndicatorScope.() -> Unit = indicator ?: {
        val indicatorCorner = LocalMioStyleKit.current.tokens.shapes.xsCorner
        TabRowDefaults.PrimaryIndicator(
            modifier = Modifier.tabIndicatorOffset(selectedTabIndex, matchContentSize = true),
            width = Dp.Unspecified,
            height = MaterialTheme.mioBorders.strong,
            color = resolvedContentColor,
            shape = MaterialTheme.mioShapes.shapeFor(
                topStart = indicatorCorner,
                topEnd = indicatorCorner,
                bottomEnd = 0.dp,
                bottomStart = 0.dp,
            ),
        )
    }
    val resolvedDivider: @Composable () -> Unit = divider ?: {
        LiquidGlassControlRenderer.Divider(
            thickness = MaterialTheme.mioBorders.hairline,
            color = LocalSurfaceEngine.current.dividerColor(),
        )
    }
    PrimaryScrollableTabRow(
        selectedTabIndex = selectedTabIndex,
        modifier = modifier,
        scrollState = scrollState ?: rememberScrollState(),
        containerColor = containerColor,
        contentColor = resolvedContentColor,
        edgePadding = edgePadding,
        indicator = resolvedIndicator,
        divider = resolvedDivider,
        tabs = tabs,
    )
}

@Composable
internal fun LiquidGlassTabImpl(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    text: (@Composable () -> Unit)?,
    icon: (@Composable () -> Unit)?,
    selectedContentColor: Color,
    unselectedContentColor: Color,
    interactionSource: MutableInteractionSource?,
) {
    val tabCorner = MaterialTheme.mioShapes.mediumCorner
    val resolvedShape = shape ?: MaterialTheme.mioShapes.shapeFor(
        topStart = tabCorner,
        topEnd = tabCorner,
        bottomEnd = 0.dp,
        bottomStart = 0.dp,
    )
    M3Tab(
        selected = selected,
        onClick = onClick,
        modifier = modifier.clip(resolvedShape),
        enabled = enabled,
        text = text,
        icon = icon,
        selectedContentColor = if (selectedContentColor != Color.Unspecified) {
            selectedContentColor
        } else {
            MaterialTheme.styleColors.colorScheme.primary
        },
        unselectedContentColor = if (unselectedContentColor != Color.Unspecified) {
            unselectedContentColor
        } else {
            MaterialTheme.styleColors.colorScheme.onSurfaceVariant
        },
        interactionSource = interactionSource,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun LiquidGlassAlertDialogImpl(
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
    val shadowPad = liquidGlassOuterShadowPadding(surfaceStyle.outerShadows)

    BasicAlertDialog(
        onDismissRequest = onDismissRequest,
        properties = properties,
    ) {
        Box(modifier = Modifier.padding(shadowPad)) {
            Box(
                modifier = modifier
                    .widthIn(min = MaterialTheme.mioBaselines.dialogMinWidth, max = MaterialTheme.mioControls.dialogMaxWidthLg)
                    .surface(surfaceStyle, resolvedShape, hazeState = null),
                propagateMinConstraints = true,
            ) {
                Column(
                    modifier = Modifier
                        .clip(resolvedShape)
                        .padding(LgDialogContentPadding),
                ) {
                    if (icon != null) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.iconContentColor) {
                            Box(
                                modifier = Modifier
                                    .padding(bottom = LgDialogIconBottomPadding)
                                    .align(Alignment.CenterHorizontally),
                            ) {
                                icon()
                            }
                        }
                    }
                    if (title != null) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                                Box(
                                    modifier = Modifier
                                        .padding(bottom = LgDialogTitleBottomPadding)
                                        .align(if (icon == null) Alignment.Start else Alignment.CenterHorizontally),
                                ) {
                                    title()
                                }
                            }
                        }
                    }
                    if (text != null) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .padding(bottom = LgDialogTextBottomPadding)
                                        .align(Alignment.Start),
                                ) {
                                    text()
                                }
                            }
                        }
                    }
                    Box(modifier = Modifier.align(Alignment.End)) {
                        CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.primary) {
                            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(
                                        space = LgDialogButtonsMainAxisSpacing,
                                        alignment = Alignment.End,
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(LgDialogButtonsCrossAxisSpacing),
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

private fun liquidGlassSliceShape(base: Shape, openTop: Boolean, openBottom: Boolean): Shape {
    if (!openTop && !openBottom) return base
    val corner = base as? CornerBasedShape ?: return base
    val zero = ZeroCornerSize
    return corner.copy(
        topStart = if (openTop) zero else corner.topStart,
        topEnd = if (openTop) zero else corner.topEnd,
        bottomEnd = if (openBottom) zero else corner.bottomEnd,
        bottomStart = if (openBottom) zero else corner.bottomStart,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiquidGlassModalBottomSheetImpl(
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
    val sheetShape = shape ?: liquidGlassSliceShape(baseOverlay, openTop = false, openBottom = true)
    val rawSurfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val surfaceStyle = if (containerColor != null) {
        rawSurfaceStyle.copy(fill = SurfaceFill.Solid(containerColor))
    } else {
        rawSurfaceStyle
    }
    val resolvedSheetState = sheetState ?: rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val resolvedInsets = contentWindowInsets ?: { BottomSheetDefaults.windowInsets }
    val topShadowPad = liquidGlassTopOuterShadowPadding(surfaceStyle.outerShadows)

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
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topShadowPad),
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
                        LiquidGlassSheetDragHandleSlot(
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

@Composable
internal fun LiquidGlassSheetDragHandleImpl() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LgDragHandlePadV),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(LgDragHandleWidth)
                .height(LgDragHandleHeight)
                .clip(CircleShape)
                .background(MaterialTheme.styleColors.colorScheme.onSurface.copy(alpha = LgDragHandleAlpha)),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiquidGlassSheetDragHandleSlot(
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
                contentDescription = LgSheetDragHandleLabel
                dismiss(label = LgSheetDismissLabel) {
                    dismissSheet()
                    true
                }
                if (sheetState.currentValue == SheetValue.PartiallyExpanded) {
                    expand(label = LgSheetExpandLabel) {
                        onLaunch { sheetState.expand() }
                        true
                    }
                } else if (sheetState.hasPartiallyExpandedState) {
                    collapse(label = LgSheetCollapseLabel) {
                        onLaunch { sheetState.partialExpand() }
                        true
                    }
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

internal fun liquidGlassOuterShadowPadding(layers: List<SurfaceShadowLayer>): PaddingValues {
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
        start = start.coerceAtMost(LgDialogMaxShadowRoom),
        top = top.coerceAtMost(LgDialogMaxShadowRoom),
        end = end.coerceAtMost(LgDialogMaxShadowRoom),
        bottom = bottom.coerceAtMost(LgDialogMaxShadowRoom),
    )
}

internal fun liquidGlassTopOuterShadowPadding(layers: List<SurfaceShadowLayer>): Dp {
    var top = 0.dp
    for (layer in layers) {
        if (layer.color.alpha <= 0f) continue
        val reach = (layer.radius + layer.spread).coerceAtLeast(0.dp)
        top = maxOf(top, (reach - layer.offsetY).coerceAtLeast(0.dp))
    }
    return top.coerceAtMost(LgDialogMaxShadowRoom)
}
