package com.mine.mio.feature.browser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors

private val HandleTouchWidth = 60.dp
private val HandleTouchHeight = 28.dp
private val MenuActionSize = 34.dp

internal const val TopHandleFadeStartScale = .42f
internal const val TopHandleMenuMinScale = .48f
internal const val TopHandleFullVisibleScale = .54f
private const val TopHandleMaxVisualScale = .94f

internal data class BrowserTopHandleVisual(
    val alpha: Float,
    val dotRadiusDp: Float,
    val dotGapDp: Float,
    val menuAllowed: Boolean,
)

// 顶部三点动态视觉：全屏不显示；缩太小时渐隐且禁长按菜单；放大超过阈值后渐显并随窗口尺寸平滑变化。
internal fun browserTopHandleVisual(scale: Float, maximized: Boolean): BrowserTopHandleVisual {
    if (maximized) return BrowserTopHandleVisual(0f, 0f, 0f, menuAllowed = false)
    val alpha = ((scale - TopHandleFadeStartScale) / (TopHandleFullVisibleScale - TopHandleFadeStartScale))
        .coerceIn(0f, 1f)
    val growth = ((scale - TopHandleFadeStartScale) / (TopHandleMaxVisualScale - TopHandleFadeStartScale))
        .coerceIn(0f, 1f)
    return BrowserTopHandleVisual(
        alpha = alpha,
        dotRadiusDp = 1.9f + .8f * growth,
        dotGapDp = 3.8f + 2.6f * growth,
        menuAllowed = scale >= TopHandleMenuMinScale,
    )
}

// 顶部悬浮无气泡裸三点控制区：拖动直接 1:1 移窗不触发菜单，静止长按触发 4 键菜单（全屏、最小化、关闭、取消）。
@Composable
internal fun BrowserTopControlPill(
    state: BrowserPanelState,
    window: BrowserWindowState,
    area: BrowserWindowSize,
    scale: Float,
    maximized: Boolean,
    onToggleMaximize: () -> Unit,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    onMoveFrom: (BrowserWindowGeometry, Float, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visual = browserTopHandleVisual(scale, maximized)
    LaunchedEffect(maximized, visual.menuAllowed) {
        if (maximized || !visual.menuAllowed) window.topMenuExpanded = false
    }
    if (maximized) return

    val haptic = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    var holdProgress by remember { mutableFloatStateOf(0f) }
    val dragDesc = stringResource(R.string.browser_window_drag)
    val gestureMod = Modifier.browserTopHandleGesture(
        window = window,
        menuAllowed = visual.menuAllowed,
        onDragStart = {
            window.topMenuExpanded = false
            val next = window.geometry.beginMove(area)
            window.geometry = next
            next
        },
        onDrag = { anchor, total -> onMoveFrom(anchor, total.x, total.y) },
        onDragStateChange = { dragging = it },
        onHoldProgress = { holdProgress = it },
        onLongPress = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            window.topMenuExpanded = true
        },
    )

    Box(modifier = modifier.padding(top = Dimens.spacingXs)) {
        AnimatedContent(targetState = window.topMenuExpanded, label = "Browser top handle") { expanded ->
            if (!expanded) {
                FramelessThreeDots(
                    state = state,
                    visual = visual,
                    dragging = dragging,
                    holdProgress = holdProgress,
                    modifier = gestureMod.semantics { contentDescription = dragDesc },
                )
            } else {
                BrowserTopActionBar(
                    onMaximize = { window.topMenuExpanded = false; onToggleMaximize() },
                    onMinimize = { window.topMenuExpanded = false; onMinimize() },
                    onClose = { window.topMenuExpanded = false; onClose() },
                    onCancel = { window.topMenuExpanded = false },
                )
            }
        }
    }
}

@Composable
private fun FramelessThreeDots(
    state: BrowserPanelState,
    visual: BrowserTopHandleVisual,
    dragging: Boolean,
    holdProgress: Float,
    modifier: Modifier = Modifier,
) {
    val animatedAlphaState = animateFloatAsState(visual.alpha, tween(160), label = "Dots alpha")
    val dragSpreadState = animateFloatAsState(if (dragging) 1f else 0f, tween(140), label = "Dots spread")
    val working = state.status == BrowserStatus.Working
    val pulseState = if (working) {
        val t = rememberInfiniteTransition(label = "Working dot")
        t.animateFloat(.55f, 1f, infiniteRepeatable(tween(750), RepeatMode.Reverse), label = "Working alpha")
    } else null
    val accent = when (state.status) {
        BrowserStatus.Working -> MaterialTheme.colorScheme.primary
        BrowserStatus.Manual -> MaterialTheme.textColors.warning
        BrowserStatus.Failed, BrowserStatus.RendererGone -> MaterialTheme.textColors.danger
        else -> null
    }
    // Canvas 常驻上树，动画进度与透明度全部在绘制期读取，避免淡入淡出期间每帧重组与反复拆装节点
    Box(modifier = modifier.size(HandleTouchWidth, HandleTouchHeight), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val animatedAlpha = animatedAlphaState.value
            if (animatedAlpha <= .01f) return@Canvas
            val dragSpread = dragSpreadState.value
            val pulse = pulseState?.value ?: 1f
            val baseR = visual.dotRadiusDp.dp.toPx() * (1f + .32f * holdProgress)
            val gap = (visual.dotGapDp.dp.toPx() + 2.4.dp.toPx() * dragSpread - 1.dp.toPx() * holdProgress)
                .coerceAtLeast(2.dp.toPx())
            val step = baseR * 2f + gap
            val cy = size.height / 2f
            val cx = size.width / 2f
            val halo = Color.Black.copy(alpha = (.32f + .12f * dragSpread) * animatedAlpha)
            val core = Color.White.copy(alpha = .94f * animatedAlpha)
            val haloExtra = 1.1.dp.toPx()
            for (i in -1..1) {
                val x = cx + i * step
                val dotColor = if (i == 0 && accent != null) accent.copy(alpha = animatedAlpha * pulse) else core
                drawCircle(halo, radius = baseR + haloExtra, center = Offset(x, cy))
                drawCircle(dotColor, radius = baseR, center = Offset(x, cy))
            }
        }
    }
}

@Composable
private fun BrowserTopActionBar(
    onMaximize: () -> Unit,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .94f),
        border = BorderStroke(BrowserWindowDimens.border, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .75f)),
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Dimens.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onMaximize, modifier = Modifier.size(MenuActionSize)) {
                Icon(AppIcons.Chat_Expand, stringResource(R.string.browser_window_maximize), Modifier.size(BrowserWindowDimens.smallIcon))
            }
            IconButton(onClick = onMinimize, modifier = Modifier.size(MenuActionSize)) {
                Icon(AppIcons.Browser_Minimize, stringResource(R.string.browser_window_minimize), Modifier.size(BrowserWindowDimens.smallIcon))
            }
            IconButton(onClick = onClose, modifier = Modifier.size(MenuActionSize)) {
                Icon(AppIcons.Close, stringResource(R.string.browser_close), Modifier.size(BrowserWindowDimens.smallIcon), tint = MaterialTheme.colorScheme.error)
            }
            TextButton(
                onClick = onCancel,
                contentPadding = PaddingValues(horizontal = Dimens.spacingS, vertical = 0.dp),
                modifier = Modifier.height(MenuActionSize),
            ) {
                Text(stringResource(R.string.browser_cancel), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun BrowserTopControlPillPreview() {
    MioTheme {
        val state = BrowserPanelState("s1", null, "https://github.com", status = BrowserStatus.Working)
        val win = BrowserWindowState(BrowserWindowGeometry.initial(BrowserWindowSize(400f, 800f)))
        BrowserTopControlPill(state, win, BrowserWindowSize(400f, 800f), .62f, false, {}, {}, {}, { _, _, _ -> })
    }
}
