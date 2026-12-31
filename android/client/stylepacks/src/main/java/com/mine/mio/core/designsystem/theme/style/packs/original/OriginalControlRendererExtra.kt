package com.mine.mio.core.designsystem.theme.style.packs.original

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenuItem as M3DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton as M3FilledIconButton
import androidx.compose.material3.FilledTonalIconButton as M3FilledTonalIconButton
import androidx.compose.material3.IconButton as M3IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem as M3ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ModalBottomSheet as M3ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedIconButton as M3OutlinedIconButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.coroutines.launch

private val OriginalValuePillPadH = 10.dp
private val OriginalValuePillPadV = 4.dp
private val OriginalAccentIndicatorSize = 6.dp
private const val OriginalInactiveIconBorderAlpha = 0.55f
private const val OriginalDisabledFilledContainerAlpha = 0.12f
private const val OriginalSheetDragHandleLabel = "拖动手柄"
private const val OriginalSheetDismissLabel = "关闭"
private const val OriginalSheetExpandLabel = "展开"
private const val OriginalSheetCollapseLabel = "收起"

@Composable
internal fun OriginalIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    colors: IconButtonColors?,
    content: @Composable () -> Unit,
) {
    M3IconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = colors ?: IconButtonDefaults.iconButtonColors(),
        content = content,
    )
}

@Composable
internal fun OriginalFilledIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    active: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    content: @Composable () -> Unit,
) {
    val kit = LocalMioStyleKit.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val resolvedShape = shape ?: kit.tokens.shapes.pill
    val defaultContainer = if (active) scheme.primary else scheme.surfaceContainerHigh
    val defaultContent = if (active) scheme.onPrimary else scheme.onSurfaceVariant
    val defaultDisabledContainer = scheme.onSurface.copy(alpha = OriginalDisabledFilledContainerAlpha)
    val defaultDisabledContent = MaterialTheme.textColors.disabled
    val resolvedColors = IconButtonDefaults.filledIconButtonColors(
        containerColor = colors?.containerColor?.takeOrElse { defaultContainer } ?: defaultContainer,
        contentColor = colors?.contentColor?.takeOrElse { defaultContent } ?: defaultContent,
        disabledContainerColor = colors?.disabledContainerColor?.takeOrElse { defaultDisabledContainer }
            ?: defaultDisabledContainer,
        disabledContentColor = colors?.disabledContentColor?.takeOrElse { defaultDisabledContent }
            ?: defaultDisabledContent,
    )
    val effectiveModifier = if (!active && enabled) {
        modifier.border(kit.borders.hairline, scheme.outlineVariant.copy(alpha = OriginalInactiveIconBorderAlpha), resolvedShape)
    } else {
        modifier
    }
    M3FilledIconButton(
        onClick = onClick,
        modifier = effectiveModifier,
        enabled = enabled,
        shape = resolvedShape,
        colors = resolvedColors,
        content = content,
    )
}

@Composable
internal fun OriginalFilledTonalIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    interactionSource: MutableInteractionSource?,
    content: @Composable () -> Unit,
) {
    M3FilledTonalIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape ?: IconButtonDefaults.filledShape,
        colors = colors ?: IconButtonDefaults.filledTonalIconButtonColors(),
        interactionSource = interactionSource,
        content = content,
    )
}

@Composable
internal fun OriginalOutlinedIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    border: BorderStroke?,
    interactionSource: MutableInteractionSource?,
    content: @Composable () -> Unit,
) {
    M3OutlinedIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape ?: IconButtonDefaults.outlinedShape,
        colors = colors ?: IconButtonDefaults.outlinedIconButtonColors(),
        border = border ?: IconButtonDefaults.outlinedIconButtonBorder(enabled),
        interactionSource = interactionSource,
        content = content,
    )
}

@Composable
internal fun OriginalListItemImpl(
    headlineContent: @Composable () -> Unit,
    modifier: Modifier,
    overlineContent: (@Composable () -> Unit)?,
    supportingContent: (@Composable () -> Unit)?,
    leadingContent: (@Composable () -> Unit)?,
    trailingContent: (@Composable () -> Unit)?,
    colors: ListItemColors?,
    tonalElevation: Dp,
    shadowElevation: Dp,
) {
    M3ListItem(
        headlineContent = headlineContent,
        modifier = modifier,
        overlineContent = overlineContent,
        supportingContent = supportingContent,
        leadingContent = leadingContent,
        trailingContent = trailingContent,
        colors = colors ?: ListItemDefaults.colors(containerColor = Color.Transparent),
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
    )
}

@Composable
internal fun OriginalDropdownMenuItemImpl(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    enabled: Boolean,
    colors: MenuItemColors?,
    contentPadding: PaddingValues,
    interactionSource: MutableInteractionSource?,
) {
    M3DropdownMenuItem(
        text = text,
        onClick = onClick,
        modifier = modifier,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        colors = colors ?: MenuDefaults.itemColors(),
        contentPadding = contentPadding,
        interactionSource = interactionSource,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OriginalModalBottomSheetImpl(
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
    val sheetShape = shape ?: originalOpenBottomShape(baseOverlay)
    val rawSurfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val surfaceStyle = if (containerColor != null) {
        rawSurfaceStyle.copy(fill = SurfaceFill.Solid(containerColor))
    } else {
        rawSurfaceStyle
    }
    val resolvedSheetState = sheetState ?: rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val resolvedInsets = contentWindowInsets ?: { BottomSheetDefaults.windowInsets }
    val topShadowPad = originalTopOuterShadowPadding(surfaceStyle.outerShadows)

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
                        OriginalSheetDragHandleSlot(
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
private fun OriginalSheetDragHandleSlot(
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
                contentDescription = OriginalSheetDragHandleLabel
                dismiss(label = OriginalSheetDismissLabel) {
                    dismissSheet()
                    true
                }
                if (sheetState.currentValue == SheetValue.PartiallyExpanded) {
                    expand(label = OriginalSheetExpandLabel) {
                        onLaunch { sheetState.expand() }
                        true
                    }
                } else if (sheetState.hasPartiallyExpandedState) {
                    collapse(label = OriginalSheetCollapseLabel) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OriginalSheetDragHandleImpl() {
    BottomSheetDefaults.DragHandle(color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant)
}

@Composable
internal fun OriginalValuePillImpl(text: String, modifier: Modifier) {
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val insetStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
    Box(
        modifier = modifier
            .surface(insetStyle, pillShape)
            .clip(pillShape)
            .padding(horizontal = OriginalValuePillPadH, vertical = OriginalValuePillPadV),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun OriginalAccentIndicatorImpl(color: Color, modifier: Modifier) {
    val resolvedColor = if (color != Color.Unspecified) color else MaterialTheme.styleColors.colorScheme.primary
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    Box(
        modifier = modifier
            .size(OriginalAccentIndicatorSize)
            .clip(pillShape)
            .background(resolvedColor),
    )
}

private fun originalOpenBottomShape(base: Shape): Shape =
    if (base is CornerBasedShape) {
        base.copy(bottomStart = ZeroCornerSize, bottomEnd = ZeroCornerSize)
    } else {
        base
    }
