package com.mine.minechat.core.designsystem.component

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// 流式形态弹窗私有尺寸与物理常数（对齐 FlClash prism_ui 双弹簧参数）
private val MorphPopupViewportMargin = 12.dp
private val MorphPopupAnchorGap = 6.dp
private val MorphPopupDefaultCorner = 18.dp
private val MorphPopupMinWidth = 144.dp
private val MorphPopupMaxWidth = 320.dp
private val MorphPopupVerticalPadding = 6.dp
private const val OpenBoundsStiffness = 400f
private const val OpenBoundsDamping = 0.754f
private const val OpenCornerStiffness = 324f
private const val OpenCornerDamping = 0.75f
private const val OpenCornerDelayMs = 70L
private const val CloseBoundsStiffness = 520f
private const val CloseBoundsDamping = 0.88f
private const val AnchorFadeSpeed = 3f

private val FullScreenPopupPositionProvider = object : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset = IntOffset.Zero
}

private val MorphPopupProperties = PopupProperties(
    focusable = false,
    dismissOnClickOutside = false,
    dismissOnBackPress = false,
    clippingEnabled = false,
)

// 流式容器变形弹窗（单锚点状态版）：从锚点按钮等比生长为菜单、收起时回缩进锚点；
// 完整遵守 ui-rules §3.12（无焦点 + 全屏拦截层 + 返回键归属 + toggle 语义）。
@Composable
fun MorphPopup(
    state: AppPopoverState,
    modifier: Modifier = Modifier,
    alignment: MorphPopupAlignment = MorphPopupAlignment.Auto,
    hideAnchorWhileOpen: Boolean = false,
    cornerRadius: Dp = MorphPopupDefaultCorner,
    anchor: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) = MorphPopup(state.expanded, state::dismiss, modifier, alignment, hideAnchorWhileOpen, cornerRadius, anchor, menuContent)

// 流式容器变形弹窗（外部状态版）：内容一次测量零重排，绘制层按外框宽占比等比缩放 + 圆角裁剪 + 双弹簧物理
@Composable
fun MorphPopup(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: MorphPopupAlignment = MorphPopupAlignment.Auto,
    hideAnchorWhileOpen: Boolean = false,
    cornerRadius: Dp = MorphPopupDefaultCorner,
    anchor: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    var anchorScreenRect by remember { mutableStateOf(Rect.Zero) }
    var mounted by remember { mutableStateOf(expanded) }
    val progress = remember { Animatable(if (expanded) 1f else 0f) }
    val cornerProgress = remember { Animatable(if (expanded) 1f else 0f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            mounted = true
            launch {
                progress.animateTo(1f, spring(OpenBoundsDamping, OpenBoundsStiffness))
            }
            launch {
                delay(OpenCornerDelayMs)
                cornerProgress.animateTo(1f, spring(OpenCornerDamping, OpenCornerStiffness))
            }
        } else if (mounted) {
            launch { cornerProgress.animateTo(0f, spring(CloseBoundsDamping, CloseBoundsStiffness)) }
            progress.animateTo(0f, spring(CloseBoundsDamping, CloseBoundsStiffness))
            mounted = false
        }
    }

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .onGloballyPositioned { coords ->
                    val pos = coords.positionOnScreen()
                    anchorScreenRect = Rect(pos.x, pos.y, pos.x + coords.size.width, pos.y + coords.size.height)
                }
                .graphicsLayer {
                    if (hideAnchorWhileOpen && mounted) {
                        alpha = (1f - progress.value * AnchorFadeSpeed).coerceIn(0f, 1f)
                    }
                },
        ) {
            anchor()
        }
        if (mounted) {
            if (expanded && LocalOnBackPressedDispatcherOwner.current != null) {
                BackHandler(onBack = onDismiss)
            }
            MorphPopupOverlay(
                anchorScreenRect = anchorScreenRect,
                progress = progress,
                cornerProgress = cornerProgress,
                alignment = alignment,
                targetCorner = cornerRadius,
                onDismiss = onDismiss,
                menuContent = menuContent,
            )
        }
    }
}

@Composable
private fun MorphPopupOverlay(
    anchorScreenRect: Rect,
    progress: Animatable<Float, *>,
    cornerProgress: Animatable<Float, *>,
    alignment: MorphPopupAlignment,
    targetCorner: Dp,
    onDismiss: () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val marginPx = with(density) { MorphPopupViewportMargin.toPx() }
    val gapPx = with(density) { MorphPopupAnchorGap.toPx() }
    val targetCornerPx = with(density) { targetCorner.toPx() }
    val containerColor = MaterialTheme.colorScheme.surfaceBright
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val morphPath = remember { Path() }
    val shadowPath = remember { Path() }

    var popupOrigin by remember { mutableStateOf<Offset?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var contentSize by remember { mutableStateOf(IntSize.Zero) }

    val anchorInPopup = remember(anchorScreenRect, popupOrigin) {
        val origin = popupOrigin ?: return@remember Rect.Zero
        anchorScreenRect.translate(-origin.x, -origin.y)
    }
    val ready = popupOrigin != null && viewport.width > 0 && contentSize.width > 0 && anchorInPopup.width > 0f
    val targetRect = remember(anchorInPopup, contentSize, viewport, alignment, marginPx, gapPx) {
        if (!ready) Rect.Zero
        else computeMorphPopupTargetRect(anchorInPopup, contentSize, viewport, marginPx, gapPx, alignment)
    }

    Popup(
        popupPositionProvider = FullScreenPopupPositionProvider,
        onDismissRequest = onDismiss,
        properties = MorphPopupProperties,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    popupOrigin = coords.positionOnScreen()
                    viewport = coords.size
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Transparent)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            )
            MorphPopupSurface(
                ready, anchorInPopup, targetRect, contentSize, progress, cornerProgress,
                targetCornerPx, containerColor, borderColor, morphPath, shadowPath,
                onMeasured = { contentSize = it }, menuContent = menuContent,
            )
        }
    }
}

@Composable
private fun MorphPopupSurface(
    ready: Boolean,
    anchor: Rect,
    target: Rect,
    contentSize: IntSize,
    progress: Animatable<Float, *>,
    cornerProgress: Animatable<Float, *>,
    targetCornerPx: Float,
    containerColor: Color,
    borderColor: Color,
    morphPath: Path,
    shadowPath: Path,
    onMeasured: (IntSize) -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .offset { IntOffset(target.left.roundToInt(), target.top.roundToInt()) }
            .width(IntrinsicSize.Max)
            .widthIn(min = MorphPopupMinWidth, max = MorphPopupMaxWidth)
            .onSizeChanged(onMeasured)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .drawWithContent {
                if (!ready || progress.value <= 0.005f) return@drawWithContent
                val frame = computeMorphPopupFrame(
                    anchor = anchor,
                    target = target,
                    contentSize = contentSize,
                    progress = progress.value,
                    cornerProgress = cornerProgress.value,
                    anchorCornerPx = minOf(anchor.width, anchor.height) / 2f,
                    targetCornerPx = targetCornerPx,
                )
                drawMorphPopupContainer(frame, target, containerColor, borderColor, morphPath, shadowPath)
            }
            .graphicsLayer {
                alpha = if (!ready) 0f else ((progress.value - 0.12f) / 0.55f).coerceIn(0f, 1f)
            }
            .padding(vertical = MorphPopupVerticalPadding),
        content = menuContent,
    )
}

@Preview(showBackground = true)
@Composable
private fun MorphPopupPreview() {
    MineChatTheme {
        val state = rememberAppPopoverState()
        MorphPopup(
            state = state,
            anchor = { Text("更多", modifier = Modifier.clickable(onClick = state::toggle)) },
        ) {
            Text("操作一", modifier = Modifier.padding(MorphPopupViewportMargin))
            Text("操作二", modifier = Modifier.padding(MorphPopupViewportMargin))
        }
    }
}
