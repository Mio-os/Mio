package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.designsystem.theme.styleColors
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import com.mine.mio.core.designsystem.theme.Dimens
import kotlinx.coroutines.launch

private val DialogContentPadding = 24.dp
private val DialogIconBottomPadding = 16.dp
private val DialogTitleBottomPadding = 16.dp
private val DialogTextBottomPadding = 24.dp
private val DialogButtonsMainAxisSpacing = 8.dp
private val DialogButtonsCrossAxisSpacing = 12.dp
private val DialogMaxShadowRoom = 16.dp
private const val SheetDragHandleLabel = "拖动手柄"
private const val SheetDismissLabel = "关闭"
private const val SheetExpandLabel = "展开"
private const val SheetCollapseLabel = "收起"

/**
 * 标准弹窗默认渲染器：真实挂载 `Modifier.surface(SurfaceSlot.DialogSurface, overlayShape, hazeState = null)`，
 * 消费当前 `StylePack.tokens.shapes.overlay` 与表面描边/阴影，严守 `LocalNavForeground` 后台自动隐藏守卫。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DefaultMioAlertDialog(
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
    val shadowPad = computeOuterShadowPadding(surfaceStyle.outerShadows)

    BasicAlertDialog(
        onDismissRequest = onDismissRequest,
        properties = properties,
    ) {
        Box(modifier = Modifier.padding(shadowPad)) {
            Box(
                modifier = modifier
                    .widthIn(min = Dimens.dialogMinWidth, max = Dimens.dialogMaxWidthLg)
                    .surface(surfaceStyle, resolvedShape, hazeState = null),
                propagateMinConstraints = true,
            ) {
                Column(
                    modifier = Modifier
                        .clip(resolvedShape)
                        .padding(DialogContentPadding),
                ) {
                    if (icon != null) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.iconContentColor) {
                            Box(
                                modifier = Modifier
                                    .padding(bottom = DialogIconBottomPadding)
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
                                        .padding(bottom = DialogTitleBottomPadding)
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
                                        .padding(bottom = DialogTextBottomPadding)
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
                                        space = DialogButtonsMainAxisSpacing,
                                        alignment = Alignment.End,
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(DialogButtonsCrossAxisSpacing),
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

/**
 * 标准底部抽屉默认渲染器：真实挂载 `Modifier.surface(SurfaceSlot.DialogSurface, sheetShape, hazeState = null, openBottom = true)`，
 * 消费当前 `StylePack.tokens.shapes.overlay` 与表面描边/阴影，保留拖拽手势、dragHandle 无障碍动作、软键盘/系统栏内边距与关闭契约。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DefaultMioModalBottomSheet(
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
    val sheetShape = shape ?: defaultSliceShape(baseOverlay, openTop = false, openBottom = true)
    val rawSurfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val surfaceStyle = if (containerColor != null) {
        rawSurfaceStyle.copy(fill = SurfaceFill.Solid(containerColor))
    } else {
        rawSurfaceStyle
    }
    val resolvedSheetState = sheetState ?: rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val resolvedInsets = contentWindowInsets ?: { BottomSheetDefaults.windowInsets }
    val topShadowPad = computeTopOuterShadowPadding(surfaceStyle.outerShadows)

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
                        SheetDragHandleSlot(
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
private fun SheetDragHandleSlot(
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
                contentDescription = SheetDragHandleLabel
                dismiss(label = SheetDismissLabel) {
                    dismissSheet()
                    true
                }
                if (sheetState.currentValue == SheetValue.PartiallyExpanded) {
                    expand(label = SheetExpandLabel) {
                        onLaunch { sheetState.expand() }
                        true
                    }
                } else if (sheetState.hasPartiallyExpandedState) {
                    collapse(label = SheetCollapseLabel) {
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

private fun computeOuterShadowPadding(layers: List<SurfaceShadowLayer>): PaddingValues {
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
        start = start.coerceAtMost(DialogMaxShadowRoom),
        top = top.coerceAtMost(DialogMaxShadowRoom),
        end = end.coerceAtMost(DialogMaxShadowRoom),
        bottom = bottom.coerceAtMost(DialogMaxShadowRoom),
    )
}

private fun computeTopOuterShadowPadding(layers: List<SurfaceShadowLayer>): Dp {
    var top = 0.dp
    for (layer in layers) {
        if (layer.color.alpha <= 0f) continue
        val reach = (layer.radius + layer.spread).coerceAtLeast(0.dp)
        top = maxOf(top, (reach - layer.offsetY).coerceAtLeast(0.dp))
    }
    return top.coerceAtMost(DialogMaxShadowRoom)
}
